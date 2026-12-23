(ns probes.06-callbacks-threads
  (:require [probe :refer [check-case]])
  (:import (java.util ArrayList)
           (java.util.function Function Consumer)))

(check-case ".forEach com fn nativa (Consumer)"
      #(let [acc (atom [])] (.forEach (doto (ArrayList.) (.add "a")) (fn [x] (swap! acc conj x))) @acc))
(check-case "future nativo (síncrono)" #(deref (future (+ 1 2))))