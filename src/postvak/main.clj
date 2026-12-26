(ns postvak.main
  "Entry point: wire config, bootstrap the category labels, run the poll loop until stopped."
  (:require [postvak.config :as config]
            [postvak.jmap :as jmap]
            [postvak.worker :as worker])
  (:gen-class))

(def stop? (atom false))

(defn mark-ok!
  "Write the time to `path` after an error-free pass; rpi's health check alerts when it goes stale."
  [path {:keys [errors]}]
  (when (and path (zero? errors))
    (spit path (quot (System/currentTimeMillis) 1000))))

(defn start!
  "Run passes against `context` on `poll-interval-ms`, until `stop?` is set. Blocks."
  [context {:keys [poll-interval-ms ok-marker] :as opts}]
  (while (not @stop?)
    (mark-ok! ok-marker (worker/run-pass! context opts))
    (Thread/sleep poll-interval-ms)))

(defn -main [& _args]
  (let [opts        (config/load-config)
        context     (-> opts :fastmail-token jmap/connect worker/bootstrap-labels!)
        main-thread (Thread/currentThread)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. (fn [] (reset! stop? true) (.interrupt main-thread))))
    (try
      (start! context opts)
      (catch InterruptedException _ nil))))

(comment
  (require '[postvak.config :as config])
  (def opts (assoc (config/load-config) :dry-run? true))
  (def context (-> opts :fastmail-token jmap/connect worker/bootstrap-labels!))
  (worker/run-pass! context opts)
  )
