;; padaria.observabilidade.log — logs estruturados em stdout, uma linha JSON por evento.
;;
;; Mesmo formato nos três binários (web, worker e tarefas): `timestamp` ISO-8601
;; em UTC, `servico`, `evento` e os campos do evento. `trace_id`, quando
;; presente, liga a linha ao trace W3C. Os campos não levam SQL, parâmetros,
;; query string, senhas nem endereços de e-mail: identificadores bastam para
;; correlacionar com o banco.
(ns padaria.observabilidade.log
  (:require [padaria.util.json :as json])
  (:import (java.time Instant)))

(defn linha
  "Texto JSON do evento, sem a quebra de linha."
  [servico evento campos]
  (json/escrever (assoc campos :timestamp (str (Instant/now)) :servico servico :evento evento)))

(defn emitir!
  "Escreve o evento em stdout e descarrega o buffer (o container lê na hora)."
  ([servico evento] (emitir! servico evento {}))
  ([servico evento campos]
   (println (linha servico evento campos))
   (flush)))
