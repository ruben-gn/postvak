(ns user
  "Dev-only REPL helpers. On the classpath solely via the :dev alias,
  so this never loads in the deploy/-main JVM."
  (:require [portal.api :as p]))

;; Portal: data inspector. `(tap> x)` (built into core) ships any value here.
;; Call (portal) once per REPL session, then tap> from anywhere.

(defonce ^:private instance (atom nil))

(defn portal
  "Open Portal (once) and route tap> into it. Returns the Portal instance."
  []
  (when-not @instance
    (reset! instance (p/open))
    (add-tap #'p/submit))
  @instance)

(defn portal-clear [] (p/clear))

(defn portal-close []
  (remove-tap #'p/submit)
  (p/close)
  (reset! instance nil))
