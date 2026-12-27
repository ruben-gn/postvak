(ns postvak.config
  "Runtime config: tokens, LLM endpoint, loop timing, dry-run flag. Env vars override files/defaults.")

(defn slurp-trimmed [path] (clojure.string/trim (slurp path)))

(defn slurp-if-exists [path] (when (.isFile (java.io.File. path)) (slurp-trimmed path)))

(defn env-or [name default] (or (System/getenv name) default))

(def backend-defaults
  {:decisions {:base-url "https://openrouter.ai/api/alpha" :model "typesafe/jev-1.13"}
   :chat      {:base-url "https://openrouter.ai/api/v1" :model "google/gemini-3.1-flash-lite"}})

(defn load-config
  "Build the config map: {:fastmail-token :llm {:backend :base-url :api-key :model}
  :poll-interval-ms :batch-size :backlog-since :dry-run? :ok-marker}."
  []
  (let [home    (System/getProperty "user.home")
        backend (keyword (env-or "LLM_BACKEND" "decisions"))
        {:keys [base-url model]} (backend-defaults backend)]
    {:fastmail-token   (or (System/getenv "FASTMAIL_TOKEN") (slurp-trimmed (str home "/.fastmail-token")))
     :llm              {:backend  backend
                        :base-url (env-or "LLM_BASE_URL" base-url)
                        :api-key  (or (System/getenv "OPENROUTER_TOKEN") (slurp-if-exists (str home "/.openrouter-token")))
                        :model    (env-or "LLM_MODEL" model)}
     :poll-interval-ms (Long/parseLong (env-or "POLL_INTERVAL_MS" "30000"))
     :batch-size       (Long/parseLong (env-or "BATCH_SIZE" "10"))
     :backlog-since    (env-or "BACKLOG_SINCE" "2025-01-01T00:00:00Z")
     :dry-run?         (not= "false" (env-or "DRY_RUN" "true"))
     :ok-marker        (System/getenv "OK_MARKER")}))

(comment
  (load-config)
  )
