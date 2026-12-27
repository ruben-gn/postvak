(ns postvak.worker
  "The core op: pull unprocessed inbox mail, classify it, and write labels+keywords back."
  (:require [postvak.jmap :as jmap]
            [postvak.classify :as classify]
            [postvak.labels :as labels]))

(defn bootstrap-labels!
  "Create any missing category mailboxes, then return context with mailboxes refreshed."
  [context]
  (let [missing (labels/missing-labels (-> context :mailboxes :by-name keys))]
    (when (seq missing)
      (jmap/create-mailboxes context missing))
    (assoc context :mailboxes (jmap/index-mailboxes (jmap/list-mailboxes context)))))

(defn permanent-error?
  "True for errors that should stop the pass rather than being retried next time:
  an auth failure, or a JMAP error type that means the request itself was bad."
  [e]
  (let [data (ex-data e)]
    (boolean (or (#{401 403} (:status data))
                 (#{"invalidArguments" "accountNotFound" "forbidden" "notFound"} (get data "type"))))))

(defn classify-one!
  "Classify one email and write its labels+keywords back, or only print them in a dry run.
  Returns {:id :category :unsure?}, or {:id :error} for a transient failure —
  the email is left unprocessed and picked up again next pass. Rethrows a
  permanent error so the pass stops instead of quietly skipping bad state."
  [context {:keys [llm dry-run?]} email]
  (let [id (get email "id")]
    (try
      (let [{:keys [category confidence]} (classify/classify llm email)
            unsure? (= confidence "low")]
        (if dry-run?
          (println (str category (when unsure? " (Unsure)") ": " (get email "subject")))
          (let [{:keys [not-updated]} (jmap/set-labels-and-keywords context id
                                                                    (labels/labels-for category unsure?)
                                                                    (labels/keywords-for category unsure? (:model llm)))]
            (when (seq not-updated)
              (throw (ex-info (str "Email/set refused: " not-updated) {})))))
        {:id id :category category :unsure? unsure?})
      (catch Exception e
        (if (permanent-error? e)
          (do (println "ERROR permanent, stopping pass — id" id ":" (.getMessage e))
              (throw e))
          (do (println "WARN transient, retrying next pass — id" id ":" (.getMessage e))
              {:id id :error true}))))))

(defn run-pass!
  "One pass: pull up to `batch-size` unprocessed inbox emails received since
  `backlog-since`, classify+write each. Logs a structured summary line and returns it."
  [context {:keys [batch-size backlog-since] :as opts}]
  (let [started (System/currentTimeMillis)
        ids     (jmap/unprocessed-email-ids context labels/labeler-keyword batch-size 0 backlog-since)
        {:keys [emails not-found]} (jmap/fetch-emails context ids)
        results (mapv (partial classify-one! context opts) emails)
        summary {:fetched     (count emails)
                 :not-found   (count not-found)
                 :categories  (frequencies (keep :category results))
                 :unsure      (count (filter :unsure? results))
                 :errors      (count (filter :error results))
                 :duration-ms (- (System/currentTimeMillis) started)}]
    (println summary)
    summary))

(comment
  (require '[postvak.config :as config])
  (def opts (config/load-config))
  (def context (-> opts :fastmail-token jmap/connect bootstrap-labels!))
  (run-pass! context (assoc opts :dry-run? true))
  )
