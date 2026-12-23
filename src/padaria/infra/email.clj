;; padaria.infra.email — envio de e-mail por SMTP com Jakarta Mail (Eclipse Angus)
;; pela ponte JVM.
;;
;; A Session vem de java.util.Properties: mapas Clojure chegam ao Java como
;; null. O destinatário usa a classe aninhada Message$RecipientType, que a
;; ponte resolve tanto por :import quanto pelo nome qualificado.
(ns padaria.infra.email
  (:import (jakarta.mail Message$RecipientType Session Transport)
           (jakarta.mail.internet InternetAddress MimeMessage)
           (java.util Properties)))

(defn sessao
  "Sessão SMTP para `host`:`porta` com timeouts de 5 s (sem autenticação,
  como no Mailpit de desenvolvimento)."
  [host porta]
  (let [p (Properties.)]
    (.setProperty p "mail.smtp.host" host)
    (.setProperty p "mail.smtp.port" (str porta))
    (.setProperty p "mail.smtp.connectiontimeout" "5000")
    (.setProperty p "mail.smtp.timeout" "5000")
    (.setProperty p "mail.smtp.writetimeout" "5000")
    (Session/getInstance p)))

(defn enviar!
  "Envia um e-mail de texto UTF-8 {:para :assunto :corpo} de `remetente`.
  `para` aceita um ou mais endereços separados por vírgula. Lança
  MessagingException em falha de conexão ou endereço."
  [sessao remetente {:keys [para assunto corpo]}]
  (let [m (MimeMessage. sessao)]
    (.setFrom m (InternetAddress. remetente "Padaria"))
    (.setRecipients m Message$RecipientType/TO (InternetAddress/parse para))
    (.setSubject m assunto "UTF-8")
    (.setText m corpo "UTF-8")
    (Transport/send m)
    :enviado))
