;; bakery.infra.email — envio de e-mail por SMTP com Jakarta Mail (Eclipse Angus)
;; pela ponte JVM.
;;
;; A Session vem de java.util.Properties: mapas Clojure chegam ao Java como
;; null. O destinatário usa a classe aninhada Message$RecipientType, que a
;; ponte resolve tanto por :import quanto pelo nome qualificado.
(ns bakery.infra.email
  (:import (jakarta.mail Message$RecipientType Session Transport)
           (jakarta.mail.internet InternetAddress MimeMessage)
           (java.util Properties)))

(defn session
  "Sessão SMTP para `host`:`port` com timeouts de 5 s (sem autenticação,
  como no Mailpit de desenvolvimento)."
  [host port]
  (let [p (Properties.)]
    (.setProperty p "mail.smtp.host" host)
    (.setProperty p "mail.smtp.port" (str port))
    (.setProperty p "mail.smtp.connectiontimeout" "5000")
    (.setProperty p "mail.smtp.timeout" "5000")
    (.setProperty p "mail.smtp.writetimeout" "5000")
    (Session/getInstance p)))

(defn send!
  "Envia um e-mail de texto UTF-8 {:to :subject :body} de `sender`.
  `to` aceita um ou mais endereços separados por vírgula. Lança
  MessagingException em falha de conexão ou endereço."
  [session sender {:keys [to subject body]}]
  (let [m (MimeMessage. session)]
    (.setFrom m (InternetAddress. sender "Padaria"))
    (.setRecipients m Message$RecipientType/TO (InternetAddress/parse to))
    (.setSubject m subject "UTF-8")
    (.setText m body "UTF-8")
    (Transport/send m)
    :sent))
