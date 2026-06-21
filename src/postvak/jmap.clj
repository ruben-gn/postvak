(ns postvak.jmap
  "Raw JMAP over HTTP+JSON against Fastmail: session, Email/query, Email/get, Email/set."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

;; First goal (REPL-driven): fetch the JMAP session.
;;   GET https://api.fastmail.com/jmap/session  with Bearer token
;;   -> parse JSON -> pull out :apiUrl and the account id.
;; Build it form-by-form in the comment block below, then promote to a defn.

(comment

  ;; token lives on the VPS, uncommitted:
  (def token (clojure.string/trim (slurp (str (System/getProperty "user.home") "/.fastmail-token"))))

  ;; session call goes here...

  )
