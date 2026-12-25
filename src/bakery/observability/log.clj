;; bakery.observability.log — logs estruturados em stdout, uma linha JSON por evento.
;;
;; Mesmo formato nos três binários (web, worker e tarefas): `timestamp` ISO-8601
;; em UTC, `service`, `event` e os campos do evento. `trace_id`, quando
;; presente, liga a linha ao trace W3C. Os campos não levam SQL, parâmetros,
;; query string, senhas nem endereços de e-mail: identificadores bastam para
;; correlacionar com o banco.
(ns bakery.observability.log
  (:require [bakery.util.json :as json])
  (:import (java.time Instant)))

(defn line
  "Texto JSON do evento, sem a quebra de linha."
  [service event fields]
  (json/write (assoc fields :timestamp (str (Instant/now)) :service service :event event)))

(defn emit!
  "Escreve o evento em stdout e descarrega o buffer (o container lê na hora)."
  ([service event] (emit! service event {}))
  ([service event fields]
   (println (line service event fields))
   (flush)))
