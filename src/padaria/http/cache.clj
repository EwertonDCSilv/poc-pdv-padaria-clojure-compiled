;; Cache privado no servidor. A autorização ocorre antes deste adaptador;
;; cookies e páginas fora da lista explícita nunca são armazenados.
(ns padaria.http.cache
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.formato :as formato]))

(defn elegivel? [req]
  (boolean (and (= :get (:method req)) (:usuario req)
                (re-matches #"/(produtos|pedidos)(/\d+)?|/painel|/relatorios" (:uri req)))))

(defn identidade [req]
  [:resposta (:uri req) (vec (sort-by first (:query req)))
   (str/includes? (get-in req [:headers :accept] "") "application/json")
   (select-keys (:usuario req) [:id :nome :email :papel :terminal_id :loja_id :loja :terminal])
   (formato/hoje)])

(defn guardar? [res]
  (and (= 200 (:status res)) (not (get-in res [:headers :set-cookie]))))

(defn responder [req f]
  (if (elegivel? req)
    (pg/com-cache (:db req) (identidade req) 5000 #(f req) guardar?)
    (f req)))
