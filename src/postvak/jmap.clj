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

(defn connect
  "Open a JMAP session and return a context: {:token, :api-url, :account-id}."
  [token]
  (let [session (get-session token)]
    {:token      token
     :api-url    (get session "apiUrl")
     :account-id (get-in session ["primaryAccounts" "urn:ietf:params:jmap:mail"])}))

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

(defn list-mailboxes
  "Fetch all mailboxes for the account; returns the vector of mailbox maps."
  [context]
  (-> (jmap-call context [["Mailbox/get" {"accountId" (:account-id context) "ids" nil} "0"]])
      (get "methodResponses")
      first
      second
      (get "list")))

(defn index-mailboxes
  "Raw Mailbox/get list -> {:by-name {name->id} :by-role {role->id}}."
  [mailboxes]

  )

(comment
  (def token (clojure.string/trim (slurp (str (System/getProperty "user.home") "/.fastmail-token"))))
  (def context (connect token))
  (list-mailboxes context)

  (def mailboxes (list-mailboxes context))
  )
