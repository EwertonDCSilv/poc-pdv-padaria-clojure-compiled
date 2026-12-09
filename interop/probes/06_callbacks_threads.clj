(ns probes.06-callbacks-threads
  (:require [sonda :refer [caso]])
  (:import (java.util ArrayList)
           (java.util.function Function Consumer)))

(caso ".forEach com fn nativa (Consumer)"
      #(let [acc (atom [])] (.forEach (doto (ArrayList.) (.add "a")) (fn [x] (swap! acc conj x))) @acc))
(caso "future nativo (síncrono)" #(deref (future (+ 1 2))))