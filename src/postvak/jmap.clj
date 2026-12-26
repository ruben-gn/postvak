(ns postvak.jmap
  "Raw JMAP over HTTP+JSON against Fastmail: session, Email/query, Email/get, Email/set."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn get-session
  "GET the Fastmail JMAP session document; returns it parsed (string keys)."
  [token]
  (-> (http/get "https://api.fastmail.com/jmap/session" {:connection-timeout 10000
                                                          :socket-timeout 60000
                                                          :oauth-token token})
      :body
      json/read-str))

(defn jmap-call
  "POST JMAP method-calls [method args call-id] with context; returns parsed response."
  [context method-calls]
  (-> (http/post (:api-url context)
                 {:connection-timeout 10000
                  :socket-timeout 60000
                  :oauth-token  (:token context)
                  :content-type :json
                  :body         (json/write-str
                                  {"using"       ["urn:ietf:params:jmap:core" "urn:ietf:params:jmap:mail"]
                                   "methodCalls" method-calls}
                                  {:escape-slash false})})
      :body
      json/read-str))

(defn single-response
  "Dig the payload out of a single-call JMAP envelope.
   Throws ex-info if the server answered with a method-level error."
  [response]
  (let [[method payload] (first (get response "methodResponses"))]
    (if (= method "error")
      (throw (ex-info (str "JMAP method error: " (get payload "type")) payload))
      payload)))

(defn list-mailboxes
  "Fetch all mailboxes for the account; returns the vector of mailbox maps."
  [context]
  (-> (jmap-call context [["Mailbox/get" {"accountId" (:account-id context) "ids" nil} "0"]])
      single-response
      (get "list")))

(defn index-by
  "Build {key -> mailbox-id} from a raw Mailbox/get list.
  key-fn derives each entry's key from a mailbox; entries whose key-fn
  returns nil are dropped."
  [key-fn mailboxes]
  (->> mailboxes
       (keep (fn [mailbox] (when-let [key (key-fn mailbox)] [key (get mailbox "id")])))
       (into {})))

(defn index-mailboxes
  "Raw Mailbox/get list -> {:by-name {name -> id} :by-role {role-kw -> id}}."
  [mailboxes]
  {:by-name (index-by #(get % "name") mailboxes)
   :by-role (index-by #(some-> (get % "role") keyword) mailboxes)})

(defn connect
  "Open a JMAP session and return a context: {:token, :api-url, :account-id, :mailboxes}."
  [token]
  (let [session (get-session token)
        base {:token      token
              :api-url    (get session "apiUrl")
              :account-id (get-in session ["primaryAccounts" "urn:ietf:params:jmap:mail"])}]
    (assoc base :mailboxes (-> base list-mailboxes index-mailboxes))))

(defn email-ids
  "Up to `limit` email ids matching filter-spec, starting at `position` in the sort
  order — internal query step."
  [context filter-spec limit position]
  (-> (jmap-call context
                 [["Email/query"
                   {"accountId" (:account-id context)
                    "filter"    filter-spec
                    "sort"      [{"property" "receivedAt" "isAscending" false}]
                    "limit"     limit
                    "position"  position}
                   "0"]])
      single-response
      (get "ids")))

(defn recent-email-ids
  "The newest `limit` inbox email ids — internal step for recent-emails."
  [{:keys [mailboxes] :as context} limit]
  (email-ids context {"inMailbox" (-> mailboxes :by-role :inbox)} limit 0))

(defn unprocessed-email-ids
  "Up to `limit` inbox email ids lacking `processed-keyword` and received at/after
  `since` (an ISO-8601 instant string), from `position` in the queue."
  [{:keys [mailboxes] :as context} processed-keyword limit position since]
  (email-ids context {"operator"   "AND"
                      "conditions" [{"inMailbox" (-> mailboxes :by-role :inbox)}
                                    {"notKeyword" processed-keyword}
                                    {"after" since}]}
             limit position))

(defn fetch-emails
  "Fetch full details for the given email ids; returns {:emails [...] :not-found [...]}.
  Requests: from, subject, preview, receivedAt, hasAttachment, listId header, List-Unsubscribe header."
  [context ids]
  (let [response (jmap-call context
                            [["Email/get"
                              {"accountId"  (:account-id context)
                               "ids"        ids
                               "properties" ["subject" "from" "receivedAt" "preview" "hasAttachment" "header:List-Id:asText" "header:List-Unsubscribe:asRaw"]}
                              "0"]])
        result (single-response response)]
    {:emails    (get result "list")
     :not-found (get result "notFound")}))

;; TODO: recent-emails does two round-trips (query then get). JMAP can chain these
;; in one request via a result back-reference (Email/get reads "#ids" from Email/query).
;; Switch to that later as the idiomatic one-request form.
(defn recent-emails
  "The latest 5 inbox emails, with full details (a vector of email maps)."
  [context]
  (:emails (fetch-emails context (recent-email-ids context 5))))

(defn create-mailboxes
  "Create mailboxes (labels) with the given names.
   Returns {:created {name -> id} :not-created {name -> set-error}}."
  [context names]
  (let [result (-> (jmap-call context
                              [["Mailbox/set" {"accountId" (:account-id context)
                                               "create"    (into {} (map (fn [name] [name {"name" name}])) names)}
                                "0"]])
                   single-response)
        created (get result "created")
        not-created (get result "notCreated")]
    {:created     (update-vals created #(get % "id"))
     :not-created not-created}))

(defn set-labels-and-keywords
  "Add the given labels (by name) and keywords to an email via Email/set.
   Returns {:updated [email-id] :not-updated {email-id set-error}}; throws on unknown label name."
  [context email-id labels keywords]
  (let [label-ids (map (-> context :mailboxes :by-name) labels)
        patch (fn [prefix elements] (into {} (map (fn [element] [(str prefix element) true])) elements))]
    (when (some nil? label-ids)
      (throw (ex-info "unknown label name" {:labels labels})))
    (let [result (single-response (jmap-call context [["Email/set"
                                                       {"accountId" (:account-id context)
                                                        "update"    {email-id (merge (patch "mailboxIds/" label-ids)
                                                                                     (patch "keywords/" keywords))}}
                                                       "0"]]))]
      {:updated     (vec (keys (get result "updated")))
       :not-updated (get result "notUpdated")})))

(comment
  (def token (clojure.string/trim (slurp (str (System/getProperty "user.home") "/.fastmail-token"))))
  (def context (connect token))
  (recent-emails context)
  (unprocessed-email-ids context postvak.labels/labeler-keyword 20 0 "2025-01-01T00:00:00Z")

  ; shape of an email (fetch-emails output):
  (def mail {"id"                            "example-email-id"
             "from"                          [{"name" "Example Sender", "email" "sender@example.com"}]
             "subject"                       "Example newsletter subject"
             "preview"                       "Example preview text for an email message. This should not contain real names, addresses, order numbers, or other personal information."
             "receivedAt"                    "2026-01-01T12:00:00Z"
             "hasAttachment"                 false
             "header:List-Id:asText"         "<newsletter.example.com>"
             "header:List-Unsubscribe:asRaw" "<https://example.com/unsub>"})
  )

