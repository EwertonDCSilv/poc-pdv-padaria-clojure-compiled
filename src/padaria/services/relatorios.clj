;; padaria.services.relatorios — monta os relatórios a partir das consultas
;; (repository.relatorios) e das regras (model.relatorio). Usado pelo painel,
;; pela página de relatórios e pelo binário padaria-tarefas (e-mail diário).
;; `enviar-resumo!` enfileira o resumo por e-mail pela outbox.
(ns padaria.services.relatorios
  (:require [padaria.db.postgres :as pg]
            [padaria.model.relatorio :as relatorio]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.relatorios :as rel]))

(defn periodo
  "Relatório completo do período [de, ate] (dias locais AAAA-MM-DD)."
  [db de ate]
  (let [balcao (rel/balcao db de ate)
        ifood (rel/ifood db de ate)]
    {:de de :ate ate
     :balcao balcao
     :ifood ifood
     :encomendas (rel/encomendas db de ate)
     :perdas (rel/perdas db de ate)
     :indicadores (relatorio/indicadores balcao ifood)
     :por_forma (relatorio/participacao (rel/por-forma db de ate))
     :horas (relatorio/horas (rel/por-hora db de ate))
     :serie (relatorio/serie-diaria de ate (rel/balcao-por-dia db de ate) (rel/ifood-por-dia db de ate))
     :top (rel/top-produtos db de ate 10)}))

(defn resumo-do-dia
  "{:assunto :corpo} do e-mail de resumo do dia `dia` para o gerente."
  [db dia]
  (let [dados (assoc (periodo db dia dia) :estoque_baixo (estoque/abaixo-do-minimo db nil))]
    {:assunto (str "Resumo do dia " dia " — Padaria")
     :corpo (relatorio/resumo-texto dia dados)}))

(defn enviar-resumo!
  "Enfileira para `destino` o resumo do dia `dia` e audita. Devolve o assunto."
  [db usuario destino dia]
  (let [{:keys [assunto corpo]} (resumo-do-dia db dia)]
    (pg/transacao db (fn [tx]
                       (outbox/email! tx destino assunto corpo)
                       (aud/registrar! tx usuario "relatorio.resumo" nil nil assunto)))
    assunto))
