;; padaria.relatorios — monta os relatórios a partir das consultas
;; (repository.relatorios) e das regras (model.relatorio). Usado pelo painel,
;; pela página de relatórios e pelo binário padaria-tarefas (e-mail diário).
(ns padaria.relatorios
  (:require [padaria.model.relatorio :as relatorio]
            [padaria.repository.estoque :as estoque]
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
