(ns probes.01-collections
  (:require [probe :refer [check-case]])
  (:import (java.util ArrayList HashMap Collections List)))

(defn java-list []
  (let [l (ArrayList.)]
    (.add l "a")
    (.add l "b")
    l))

(check-case "ArrayList .add/.size/.get" #(let [l (java-list)] [(.size l) (.get l 1)]))
(check-case "count em handle ArrayList" #(count (java-list)))
(check-case "iterator manual .hasNext/.next" #(let [it (.iterator (java-list))]
                                          (loop [acc []] (if (.hasNext it) (recur (conj acc (.next it))) acc))))
(check-case "ArrayList. com vetor nativo (Collection)" #(.size (ArrayList. ["x" "y" "z"])))
(check-case "HashMap .put/.get" #(let [m (HashMap.)] (.put m "k" 1) (.get m "k")))
(check-case "HashMap. com mapa nativo" #(.size (HashMap. {"a" 1 "b" 2})))
(check-case "get em handle HashMap" #(let [m (HashMap.)] (.put m "k" 1) (get m "k")))
(check-case "Collections/singletonList" #(.get (Collections/singletonList "t") 0))
(check-case "List/of 2 args" #(.size (List/of "a" "b")))
(check-case "List/of 5 args" #(.size (List/of "a" "b" "c" "d" "e")))
(check-case "List/of 12 args (varargs)" #(.size (List/of "1" "2" "3" "4" "5" "6" "7" "8" "9" "10" "11" "12")))
(check-case "Collections/sort em handle" #(let [l (doto (ArrayList.) (.add "c") (.add "a") (.add "b"))] (Collections/sort l) (str l)))
(check-case "retorno List vira valor nativo?" #(vector? (List/of "a")))
(check-case "str de handle List" #(str (List/of "a" "b")))
(check-case "= entre handles iguais" #(= (List/of "a") (List/of "a")))
(check-case "handle como chave de mapa nativo" #(get {(List/of "a") :v} (List/of "a")))
