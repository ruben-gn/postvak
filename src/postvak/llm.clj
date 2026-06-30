(ns postvak.llm
  "Structured chat with a local llama-server model."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn chat
  "Ask the model `input` under `system` instruction, answers with a map constrained to `schema`."
  [instructions input schema]
  (-> (http/post "http://localhost:11434/v1/chat/completions"
                 {:content-type :json
                  :body         (json/write-str {"messages"        [{"role"    "system"
                                                                     "content" instructions}
                                                                    {"role"    "user"
                                                                     "content" input}]
                                                 "response_format" {"type"        "json_schema"
                                                                    "json_schema" {"name"   "out"
                                                                                   "schema" schema}}
                                                 "stream"          false
                                                 "temperature"     0
                                                 "max_tokens"      512
                                                 })})
      :body
      json/read-str
      (get-in ["choices" 0 "message" "content"])
      json/read-str))


(comment
  (def schema {"type"       "object"
               "required"   ["answer"]
               "properties" {"answer" {"type" "string"}}})

  (chat "Be brief but complete. Answer only in pirate" "Who is the best character from the tv-show friends?" schema)
  ;; {"answer" "Ross Geller, the eternal optimist and the one true Gellar, is the best character from Friends, arr matey!"}
  )
