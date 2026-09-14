(ns postvak.config
  "Runtime config: tokens, LLM endpoint, loop timing, dry-run flag. Env vars override files/defaults.")

(defn slurp-trimmed [path] (clojure.string/trim (slurp path)))

(defn env-or [name default] (or (System/getenv name) default))

(defn load-config
  "Build the config map: {:fastmail-token :llm {:base-url :api-key :model}
  :poll-interval-ms :batch-size :backlog-since :dry-run?}."
  []
  (let [home (System/getProperty "user.home")]
    {:fastmail-token   (env-or "FASTMAIL_TOKEN" (slurp-trimmed (str home "/.fastmail-token")))
     :llm              {:base-url (env-or "LLM_BASE_URL" "https://openrouter.ai/api/v1")
                        :api-key  (env-or "OPENROUTER_TOKEN" (slurp-trimmed (str home "/.openrouter-token")))
                        :model    (env-or "LLM_MODEL" "google/gemini-3.1-flash-lite")}
     :poll-interval-ms (Long/parseLong (env-or "POLL_INTERVAL_MS" "30000"))
     :batch-size       (Long/parseLong (env-or "BATCH_SIZE" "10"))
     :backlog-since    (env-or "BACKLOG_SINCE" "2025-01-01T00:00:00Z")
     :dry-run?         (not= "false" (env-or "DRY_RUN" "true"))}))

(comment
  (load-config)
  )
