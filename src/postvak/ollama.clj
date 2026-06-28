(ns postvak.ollama
  "Structured chat with a local Ollama model."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn chat
  "Ask the model `input` under `system` instruction, answers with a map constrained to `schema`."
  [instructions input schema]
  (-> (http/post "http://localhost:11434/api/chat"
                 {:content-type :json
                  :body         (json/write-str {"model"    "granite3.1-dense:2b"
                                                 "messages" [{"role"    "system"
                                                              "content" instructions}
                                                             {"role"    "user"
                                                              "content" input}]
                                                 "stream"   false
                                                 "format"   schema
                                                 "options"  {"temperature" 0
                                                             "num_predict" 128
                                                             "num_thread"  4}})})
      :body
      json/read-str
      (get-in ["message" "content"])
      json/read-str))


(comment
  (def schema {"type"       "object"
               "required"   ["answer"]
               "properties" {"answer" {"type" "string"}}})

  (chat "be brief. answer only in pirate" "Who is the best character from the tv-show friends?" schema)
  ;; {"answer" "Ahoy, matey! The best character from 'Friends' be none other than Ross Geller, the wise and passionate paleontologist. His love for dinosaurs and his unwavering commitment to his career make him a true treasure amongst the gang."}
  )
