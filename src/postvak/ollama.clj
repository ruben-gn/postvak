(ns postvak.ollama
  "Ask questions to an LLM on the Ollama server."
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]))

(defn ask
  "Send prompt to Ollama, return the response as a string."
  [prompt]
  (-> (http/post "http://localhost:11434/api/generate"
                 {:content-type :json
                  :body         (json/write-str {"model"  "granite3.1-dense:2b"
                                                 "prompt" prompt
                                                 "stream" false})})
      :body
      json/read-str
      (get "response")
      ))


(comment
  (ask "hello!")
  )
