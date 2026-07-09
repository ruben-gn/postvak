(ns postvak.labels
  (:require [clojure.string :as str]
            [postvak.classify :as classify]))

(def labeler-keyword "ai_labeler_v1")
(defn label-name [category] (str "AI_" category))

(def all-labels
  (let [categories (get-in classify/cat-schema ["properties" "category" "enum"])]
    (conj (mapv label-name categories)
          (label-name "Unsure"))))

(defn missing-labels
  "AI_* labels not yet on the server"
  [existing-labels]
  (remove (set existing-labels) all-labels))

(defn labels-for
  "Returns a vector of label names for the category and certainty."
  [category unsure?]
  (cond-> [(label-name category)]
    unsure? (conj (label-name "Unsure"))))

(defn category-keyword
  [category]
  (str "ai_category_" (str/lower-case category)))

(defn keywords-for
  "Returns the vector of keywords for the category."
  [category]
  [(category-keyword category) labeler-keyword])
