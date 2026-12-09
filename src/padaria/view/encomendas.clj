;; padaria.view.encomendas — páginas HTML (sem JavaScript) das encomendas.
(ns padaria.view.encomendas
  (:require [clojure.string :as str]
            [padaria.model.encomenda :as encomenda]
            [padaria.view.componentes :as c]
            [padaria.view.layout :refer [h pagina]]))

(def ^:private rotulos-acao
  {"produzir" "Iniciar produção" "pronta" "Marcar pronta" "entregar" "Entregar ao cliente" "cancelar" "Cancelar"})

(defn- linhas
  [encomendas]
  (map (fn [e] [(str "<a href=\"/encomendas/" (:id e) "\">#" (:id e) "</a>")
                (h (subs (str (:retirada_local e) "T00:00") 11 16)) (h (:cliente e)) (h (:descricao e))
                (c/moeda (:valor e)) (c/moeda (:saldo e)) (c/tag (:status e))])
       encomendas))

(def ^:private cabecalhos ["ENCOMENDA" "HORA" "CLIENTE" "DESCRIÇÃO" "VALOR" "A RECEBER" "STATUS"])

(defn agenda
  "Agenda por dia, ou lista filtrada por status."
  [usuario {:keys [agenda lista status status_validos mensagem alerta]}]
  (pagina usuario "Encomendas"
          (str (c/aviso mensagem alerta)
               (c/cabecalho "Encomendas" "Bolos, tortas e salgados com dia e hora para retirar.")
               "<p class=\"acoes\">" (c/link "/encomendas/nova" "+ Nova encomenda" "")
               (c/link "/encomendas" "Agenda")
               (str/join "" (map #(c/link (str "/encomendas?status=" %) (get encomenda/rotulos-status % %) (if (= % status) "" "sec")) status_validos))
               "</p>"
               (if (seq status)
                 (c/painel (get encomenda/rotulos-status status status) (c/tabela cabecalhos (linhas lista) "Nenhuma encomenda neste status."))
                 (if (empty? agenda)
                   "<p class=\"empty-state\">Nenhuma encomenda em aberto.</p>"
                   (str/join "" (map (fn [d] (c/painel (str (:rotulo d) " — " (:dia d))
                                                       (c/tabela cabecalhos (linhas (:encomendas d)))))
                                     agenda)))))))

(defn formulario
  "Formulário de nova encomenda."
  [usuario {:keys [campos erros]}]
  (let [campo (fn [k rotulo attrs] (c/campo {:nome (name k) :rotulo rotulo :valor (get campos k) :erro (get erros k) :attrs attrs}))]
    (pagina usuario "Nova encomenda"
            (str (c/cabecalho "Nova encomenda" "Registre o pedido, o sinal e quando o cliente vem buscar.")
                 (c/form-post "/encomendas"
                              (str (campo :cliente "Cliente" "required maxlength=\"120\"")
                                   (campo :telefone "Telefone" "required inputmode=\"tel\"")
                                   (campo :email "E-mail (opcional, para avisos)" "type=\"email\"")
                                   (campo :descricao "O que vai ser feito" "required maxlength=\"500\"")
                                   (campo :valor "Valor total (R$)" "required inputmode=\"decimal\"")
                                   (campo :sinal "Sinal pago (R$)" "inputmode=\"decimal\"")
                                   (c/campo {:nome "data" :rotulo "Data de retirada" :tipo "date" :valor (:data campos) :erro (:data erros)})
                                   (c/campo {:nome "hora" :rotulo "Hora" :tipo "time" :valor (:hora campos)})
                                   (campo :observacao "Observação" "maxlength=\"300\"")
                                   "<p class=\"acoes\">" (c/botao "Salvar") (c/link "/encomendas" "Cancelar") "</p>")
                              nil "form-card")))))

(defn detalhe
  "Página de uma encomenda com as ações possíveis."
  [usuario {e :encomenda :keys [mensagem alerta]}]
  (pagina usuario (str "Encomenda #" (:id e))
          (str (c/aviso mensagem alerta)
               "<h2>Encomenda #" (:id e) " " (c/tag (:status e)) "</h2>"
               "<div class=\"detail-card\"><p><strong>Cliente:</strong> " (h (:cliente e))
               "<br><strong>Telefone:</strong> " (h (:telefone e))
               (if (:email e) (str "<br><strong>E-mail:</strong> " (h (:email e))) "")
               "<br><strong>Retirada:</strong> " (h (:retirada_texto e))
               "<br><strong>Pedido:</strong> " (h (:descricao e))
               (if (:observacao e) (str "<br><strong>Observação:</strong> " (h (:observacao e))) "")
               "</p><p><strong>Valor:</strong> " (c/moeda (:valor e)) " · <strong>Sinal:</strong> " (c/moeda (:sinal e))
               " · <strong>A receber:</strong> " (c/moeda (:saldo e)) "</p></div>"
               "<div class=\"acoes\">" (c/link "/encomendas" "Voltar")
               (str/join "" (map (fn [a] (c/form-post (str "/encomendas/" (:id e) "/status")
                                                      (str (c/oculto "acao" a) (c/oculto "de" (:status e))
                                                           (c/botao (get rotulos-acao a) (if (= a "cancelar") "perigo" "")))
                                                      (when (= a "cancelar") "Cancelar esta encomenda?")))
                                 (:acoes e)))
               "</div>")))
