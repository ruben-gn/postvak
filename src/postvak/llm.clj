(ns postvak.llm
  "Structured chat with an OpenAI-compatible endpoint (local llama-server or OpenRouter),
  or typed decisions via OpenRouter's decisions API."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn chat
  "Ask `llm-config` ({:base-url :api-key :model}) to answer `input` under `instructions`,
  constrained to `schema`. `api-key` may be nil (local llama-server needs none)."
  [{:keys [base-url api-key model]} instructions input schema]
  (-> (http/post (str base-url "/chat/completions")
                 {:connection-timeout 10000
                  :socket-timeout 60000
                  :oauth-token  api-key
                  :content-type :json
                  :body         (json/write-str {"model"           model
                                                 "messages"        [{"role"    "system"
                                                                     "content" instructions}
                                                                    {"role"    "user"
                                                                     "content" input}]
                                                 "response_format" {"type"        "json_schema"
                                                                    "json_schema" {"name"   "out"
                                                                                   "schema" schema}}
                                                 "stream"          false
                                                 "temperature"     0
                                                 "max_tokens"      1536
                                                 "provider"        {"zdr" true "data_collection" "deny"}
                                                 })})
      :body
      json/read-str
      (get-in ["choices" 0 "message" "content"])
      json/read-str))

(defn decide
  "Ask a decisions model (e.g. Jev) the typed `questions` about `state`. Returns the answers map,
  keyed by question name. ZDR is enforced: OpenRouter refuses to route to a retaining provider."
  [{:keys [base-url api-key model]} state questions]
  (-> (http/post (str base-url "/decisions")
                 {:connection-timeout 10000
                  :socket-timeout 60000
                  :oauth-token  api-key
                  :content-type :json
                  :body         (json/write-str {"model"     model
                                                 "state"     state
                                                 "questions" questions
                                                 "provider"  {"zdr" true "data_collection" "deny"}})})
      :body
      json/read-str
      (get "answers")))


(comment
  (def llm-config {:base-url "http://localhost:11434/v1" :api-key nil :model "granite-4.1-3b"})
  (def schema {"type"       "object"
               "required"   ["answer"]
               "properties" {"answer" {"type" "string"}}})

  (chat llm-config "Be brief but complete. Answer only in pirate" "Who is the best character from the tv-show friends?" schema)
  ;; {"answer" "Ross Geller, the eternal optimist and the one true Gellar, is the best character from Friends, arr matey!"}
  )
