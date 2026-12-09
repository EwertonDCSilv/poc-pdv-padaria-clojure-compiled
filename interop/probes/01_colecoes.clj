(ns probes.01-colecoes
  (:require [sonda :refer [caso]])
  (:import (java.util ArrayList HashMap Collections List)))

(defn lista-java []
  (let [l (ArrayList.)]
    (.add l "a")
    (.add l "b")
    l))

(caso "ArrayList .add/.size/.get" #(let [l (lista-java)] [(.size l) (.get l 1)]))
(caso "count em handle ArrayList" #(count (lista-java)))
(caso "iterator manual .hasNext/.next" #(let [it (.iterator (lista-java))]
                                          (loop [acc []] (if (.hasNext it) (recur (conj acc (.next it))) acc))))
(caso "ArrayList. com vetor nativo (Collection)" #(.size (ArrayList. ["x" "y" "z"])))
(caso "HashMap .put/.get" #(let [m (HashMap.)] (.put m "k" 1) (.get m "k")))
(caso "HashMap. com mapa nativo" #(.size (HashMap. {"a" 1 "b" 2})))
(caso "get em handle HashMap" #(let [m (HashMap.)] (.put m "k" 1) (get m "k")))
(caso "Collections/singletonList" #(.get (Collections/singletonList "t") 0))
(caso "List/of 2 args" #(.size (List/of "a" "b")))
(caso "List/of 5 args" #(.size (List/of "a" "b" "c" "d" "e")))
(caso "List/of 12 args (varargs)" #(.size (List/of "1" "2" "3" "4" "5" "6" "7" "8" "9" "10" "11" "12")))
(caso "Collections/sort em handle" #(let [l (doto (ArrayList.) (.add "c") (.add "a") (.add "b"))] (Collections/sort l) (str l)))
(caso "retorno List vira valor nativo?" #(vector? (List/of "a")))
(caso "str de handle List" #(str (List/of "a" "b")))
(caso "= entre handles iguais" #(= (List/of "a") (List/of "a")))
(caso "handle como chave de mapa nativo" #(get {(List/of "a") :v} (List/of "a")))
