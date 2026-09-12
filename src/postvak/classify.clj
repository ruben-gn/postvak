(ns postvak.classify
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [postvak.llm :as llm]))

(def rules (slurp (io/resource "classifier_rules_v1.txt")))

(def cat-schema
  {"type"       "object"
   "required"   ["category" "confidence"]
   "properties" {"category"   {"type" "string"
                               "enum" ["Promo" "Newsletter" "Purchase" "Notices" "Work" "Personal" "Other"]}
                 "confidence" {"type" "string" "enum" ["high" "low"]}}})

(defn yn [p] (if p "yes" "no"))

(defn blob
  "Render an email's JMAP map into the classifier input string."
  [{:strs      [from subject preview hasAttachment]
    list-id    "header:List-Id:asText"
    list-unsub "header:List-Unsubscribe:asRaw"}]
  (let [{:strs [name email]} (first from)
        sender (if (str/blank? name) email name)
        domain (some-> email str/lower-case (str/split #"@") last)
        preview (str/trim (or preview ""))
        bulk (boolean (or list-id list-unsub))]
    (str/join "\n"
              [(str "From: " sender " <" domain ">")
               (str "Subject: " subject)
               (str "Preview: " preview)
               (str "Bulk: " (yn bulk))
               (str "Attachment: " (yn hasAttachment))])))

(defn classify
  "Puts an email into a category, via `llm-config`. Returns a map of :category and :confidence level."
  [llm-config email]
  (-> (llm/chat llm-config rules (blob email) cat-schema) (update-keys keyword)))

(comment
  (require 'postvak.jmap 'postvak.config)
  (def llm-config (:llm (postvak.config/load-config)))
  (def mails (postvak.jmap/recent-emails postvak.jmap/context))
  (map (juxt blob (partial classify llm-config)) mails)
  )