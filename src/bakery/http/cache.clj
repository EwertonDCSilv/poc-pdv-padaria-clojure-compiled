;; Cache privado no servidor. A autorização ocorre antes deste adaptador;
;; cookies e páginas fora da lista explícita nunca são armazenados.
(ns bakery.http.cache
  (:require [clojure.string :as str]
            [bakery.db.postgres :as pg]
            [bakery.util.format :as format]
            [bakery.util.json :as json]))

(defn eligible? [req]
  (boolean (and (= :get (:method req)) (:user req)
                (re-matches #"/(products|orders)(/\d+)?|/dashboard|/reports" (:uri req)))))

(defn cache-identity [req]
  [:response (:uri req) (vec (sort-by first (:query req)))
   (str/includes? (get-in req [:headers :accept] "") "application/json")
   (select-keys (:user req) [:id :name :email :role :terminal_id :store_id :store :terminal :current_store_id])
   (format/today)])

(defn keep? [res]
  (and (= 200 (:status res))
       (not (some #(= "set-cookie" (str/lower-case (name %)))
                  (keys (:headers res))))))

(defn encode
  "Empacota os metadados JSON em uma linha e guarda o corpo textual bruto."
  [{:keys [status headers body]}]
  (str (json/write {:version 1 :status status :headers headers
                       :size (count body)})
       "\n" body))

(defn decode
  "Lê somente os metadados JSON. Entradas inválidas viram misses no cache."
  [text]
  (let [end (str/index-of text "\n")]
    (when-not end
      (throw (ex-info "Metadados do cache HTTP ausentes" {})))
    (let [{:keys [version status headers size]} (json/parse (subs text 0 end))
          body (subs text (inc end))
          res {:status status :headers headers :body body}]
      (when-not (and (= 1 version) (map? headers) (= (count body) size)
                     (every? #(or (string? %) (and (vector? %) (every? string? %)))
                             (vals headers))
                     (keep? res))
        (throw (ex-info "Entrada de cache HTTP inválida" {})))
      res)))

(defn respond [req f]
  (if (eligible? req)
    (pg/with-cache (:db req) [:raw-body-v1 (cache-identity req)] 5000 #(f req)
                  #(and (keep? %) (map? (:headers %)) (string? (:body %)))
                  [encode decode])
    (f req)))
