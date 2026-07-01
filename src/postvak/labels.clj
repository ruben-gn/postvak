(ns postvak.labels
  (:require [postvak.classify :as classify]))

(def all-labels
  (let [categories (get-in classify/cat-schema ["properties" "category" "enum"])]
    (conj (mapv #(str "AI_" %) categories)
          "AI_Unsure")))

(defn missing-labels
  "AI_* labels not yet on the server"
  [existing-labels]
  (remove (set existing-labels) all-labels))

