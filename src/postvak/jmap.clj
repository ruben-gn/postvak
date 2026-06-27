(ns postvak.jmap
  "Raw JMAP over HTTP+JSON against Fastmail: session, Email/query, Email/get, Email/set."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn get-session
  "GET the Fastmail JMAP session document; returns it parsed (string keys)."
  [token]
  (-> (http/get "https://api.fastmail.com/jmap/session" {:oauth-token token})
      :body
      json/read-str))

(defn jmap-call
  "POST JMAP method-calls [method args call-id] with context; returns parsed response."
  [context method-calls]
  (-> (http/post (:api-url context)
                 {:oauth-token  (:token context)
                  :content-type :json
                  :body         (json/write-str
                                  {"using"       ["urn:ietf:params:jmap:core" "urn:ietf:params:jmap:mail"]
                                   "methodCalls" method-calls}
                                  {:escape-slash false})})
      :body
      json/read-str))

(defn- single-response
  "Dig the payload out of a single-call JMAP envelope."
  [response]
  (-> response (get "methodResponses") first second))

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

(defn email-query
  "Query the newest 5 Inbox emails; returns the raw Email/query response."
  [{:keys [account-id mailboxes] :as context}]
  (-> (jmap-call context
                 [["Email/query"
                   {"accountId" account-id
                    "filter"    {"inMailbox" (-> mailboxes :by-role :inbox)}
                    "sort"      [{"property" "receivedAt" "isAscending" false}]
                    "limit"     5}
                   "0"]])
      single-response
      (get "ids")))

(defn email-get
  "Fetch the given emails by id; returns {:emails [...] :not-found [...]}.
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

(comment
  (def token (clojure.string/trim (slurp (str (System/getProperty "user.home") "/.fastmail-token"))))
  (def context (connect token))
  (email-query context)
  (def mails (email-get context (email-query context)))
  )
