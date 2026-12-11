;; Copy-boundary diagnostic; no database, Redis, JSON or network operations.
(ns interop-strings
  (:import (bench InteropEcho)))

(defn measure [round size]
  (let [text (apply str (repeat size "x"))
        calls 1000
        start (InteropEcho/nanos)
        out (loop [i 0 last ""]
              (if (= i calls) last
                  (recur (inc i) (InteropEcho/echo text))))
        elapsed (- (InteropEcho/nanos) start)]
    (when-not (= text out) (throw (ex-info "checksum mismatch" {})))
    (println round size calls elapsed (count out))))

(doseq [round (range -3 7)]
  (doseq [size (if (even? round) [64 1024 66026] [66026 1024 64])]
    (measure round size)))
