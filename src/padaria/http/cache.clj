;; Cache privado no servidor. A autorização ocorre antes deste adaptador;
;; cookies e páginas fora da lista explícita nunca são armazenados.
(ns padaria.http.cache
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.util.formato :as formato]
            [padaria.util.json :as json]))

(defn elegivel? [req]
  (boolean (and (= :get (:method req)) (:usuario req)
                (re-matches #"/(produtos|pedidos)(/\d+)?|/painel|/relatorios" (:uri req)))))

(defn identidade [req]
  [:resposta (:uri req) (vec (sort-by first (:query req)))
   (str/includes? (get-in req [:headers :accept] "") "application/json")
   (select-keys (:usuario req) [:id :nome :email :papel :terminal_id :loja_id :loja :terminal :loja_atual_id])
   (formato/hoje)])

(defn guardar? [res]
  (and (= 200 (:status res))
       (not (some #(= "set-cookie" (str/lower-case (name %)))
                  (keys (:headers res))))))

(defn codificar
  "Empacota os metadados JSON em uma linha e guarda o corpo textual bruto."
  [{:keys [status headers body]}]
  (str (json/escrever {:versao 1 :status status :headers headers
                       :tamanho (count body)})
       "\n" body))

(defn decodificar
  "Lê somente os metadados JSON. Entradas inválidas viram misses no cache."
  [texto]
  (let [fim (str/index-of texto "\n")]
    (when-not fim
      (throw (ex-info "Metadados do cache HTTP ausentes" {})))
    (let [{:keys [versao status headers tamanho]} (json/ler (subs texto 0 fim))
          body (subs texto (inc fim))
          res {:status status :headers headers :body body}]
      (when-not (and (= 1 versao) (map? headers) (= (count body) tamanho)
                     (every? #(or (string? %) (and (vector? %) (every? string? %)))
                             (vals headers))
                     (guardar? res))
        (throw (ex-info "Entrada de cache HTTP inválida" {})))
      res)))

(defn responder [req f]
  (if (elegivel? req)
    (pg/com-cache (:db req) [:corpo-bruto-v1 (identidade req)] 5000 #(f req)
                  #(and (guardar? %) (map? (:headers %)) (string? (:body %)))
                  [codificar decodificar])
    (f req)))
