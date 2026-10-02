(ns postvak.labels
  (:require [clojure.string :as str]
            [postvak.classify :as classify]))

(def labeler-keyword "ai_labeler_v1")

(def all-labels
  (let [categories (get-in classify/cat-schema ["properties" "category" "enum"])]
    (conj (vec categories) "Unsure")))

(defn missing-labels
  "Labels not yet on the server"
  [existing-labels]
  (remove (set existing-labels) all-labels))

(defn labels-for
  "Returns a vector of label names for the category and certainty."
  [category unsure?]
  (cond-> [category]
    unsure? (conj "Unsure")))

(defn category-keyword
  [category]
  (str "ai_category_" (str/lower-case category)))

(defn model-keyword
  "Keyword recording which model produced a label. Replaces `/` and `.` since
  JMAP keywords sit as a single path segment in the Email/set patch (`keywords/<kw>`)
  and a raw `/` would be read as a path separator."
  [model-id]
  (str "ai_model_" (str/replace model-id #"[/.]" "-")))

(def unsure-keyword
  "Immutable mirror of the Unsure label: once the user removes the label, this still
  says the model was unsure, so an unchanged category reads as a confirmation."
  "ai_unsure")

(defn keywords-for
  "Returns the vector of keywords for the category, certainty and producing model."
  [category unsure? model-id]
  (cond-> [(category-keyword category) labeler-keyword (model-keyword model-id)]
    unsure? (conj unsure-keyword)))
