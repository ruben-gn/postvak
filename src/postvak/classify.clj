(ns postvak.classify
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [postvak.llm :as llm]))

(def rules (slurp (io/resource "classifier_rules_v2.txt")))

(def cat-schema
  {"type"       "object"
   "required"   ["category" "confidence"]
   "properties" {"category"   {"type" "string"
                               "enum" ["Feed" "Purchase" "Notice" "Work" "Personal" "Other"]}
                 "confidence" {"type" "string" "enum" ["high" "low"]}}})

(defn criteria-question
  "Turn `rules` into a decisions Choice: each category block becomes that option's criteria,
  the intro plus boundary rules become the instructions. Mirrors eval `--mode criteria`."
  [rules]
  (let [[head more]     (str/split rules #"Categories:" 2)
        [cats boundary] (str/split more #"Boundary rules" 2)
        criteria        (into {} (for [block (str/split (str/trim cats) #"\n(?=- \w+ — )")
                                       :let [[_ name desc] (re-matches #"(?s)- (\w+) — (.*)" block)]]
                                   [name (str/join " " (str/split (str/trim desc) #"\s+"))]))
        intro           (->> (str/split-lines (str/trim head))
                             (remove #(str/starts-with? % "Reply with JSON"))
                             (str/join "\n"))]
    (assert (= (set (keys criteria)) (set (get-in cat-schema ["properties" "category" "enum"]))))
    {"category" {"type"         "choice"
                 "instructions" (str/trim (str intro "\n\nBoundary rules" boundary))
                 "criteria"     criteria}}))

(def category-question (criteria-question rules))

;; Below this Jev confidence the email is labelled unsure. On the v2 eval set it flags 0/4 misses, 4/112 hits (v1: 4/5 and 3/111).
(def min-confidence 0.6)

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
               (str "Bulk: " (yn bulk) "    Attachment: " (yn hasAttachment))])))

(defn classify
  "Puts an email into a category, via `llm-config`. Returns a map of :category and :confidence level."
  [llm-config email]
  (case (:backend llm-config)
    :chat      (-> (llm/chat llm-config rules (blob email) cat-schema) (update-keys keyword))
    :decisions (let [{:strs [choice confidence]} (get (llm/decide llm-config (blob email) category-question)
                                                      "category")]
                 {:category   choice
                  :confidence (if (< confidence min-confidence) "low" "high")})))

(comment
  (require 'postvak.jmap 'postvak.config)
  (def llm-config (:llm (postvak.config/load-config)))
  (def mails (postvak.jmap/recent-emails postvak.jmap/context))
  (map (juxt blob (partial classify llm-config)) mails)
  )