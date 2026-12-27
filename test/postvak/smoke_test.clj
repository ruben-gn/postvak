(ns postvak.smoke-test
  "One pass over a fake mailbox: the mail gets classified and labelled."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [postvak.jmap :as jmap]
            [postvak.worker :as worker]))

(def mailboxes
  (into [{"id" "inbox" "name" "Inbox" "role" "inbox"}]
        (for [label ["Feed" "Purchase" "Notice" "Work" "Personal" "Other" "Unsure"]]
          {"id" (str "id-" label) "name" label})))

(defn fake-post [updates url {:keys [body]}]
  (let [[method args] (first (get (json/read-str body) "methodCalls"))
        reply (case method
                nil           {"answers" {"category" {"choice" "Feed" "confidence" 0.9}}}
                "Mailbox/get" {"list" mailboxes}
                "Email/query" {"ids" ["m1"]}
                "Email/get"   {"list" [{"id" "m1" "subject" "Hi" "from" [{"email" "a@example.com"}]}]}
                "Email/set"   (do (swap! updates conj (get args "update"))
                                  {"updated" {"m1" nil}}))]
    (is (= (nil? method) (str/ends-with? url "/decisions")))
    {:body (json/write-str (if method {"methodResponses" [[method reply "0"]]} reply))}))

(deftest labels-a-mail
  (let [updates (atom [])]
    (with-redefs [http/get  (fn [_ _] {:body (json/write-str {"apiUrl" "http://jmap"})})
                  http/post (partial fake-post updates)]
      (let [context (-> "token" jmap/connect worker/bootstrap-labels!)
            summary (worker/run-pass! context {:llm          {:backend :decisions :base-url "http://llm" :model "m/1"}
                                               :batch-size   10
                                               :backlog-since "2025-01-01T00:00:00Z"
                                               :dry-run?     false})]
        (is (= {"Feed" 1} (:categories summary)))
        (is (= [{"m1" {"mailboxIds/id-Feed"        true
                       "keywords/ai_category_feed" true
                       "keywords/ai_labeler_v1"    true
                       "keywords/ai_model_m-1"     true}}]
               @updates))))))
