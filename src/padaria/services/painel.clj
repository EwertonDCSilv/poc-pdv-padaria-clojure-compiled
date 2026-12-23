;; padaria.services.painel — o dia da padaria num relance: vendas do balcão e
;; do iFood, lojas, caixas, encomendas, reposição e mais vendidos.
(ns padaria.services.painel
  (:require [padaria.db.postgres :as pg]
            [padaria.util.formato :as formato]
            [padaria.model.relatorio :as relatorio]
            [padaria.model.usuario :as usuario]
            [padaria.repository.caixa :as caixa]
            [padaria.repository.encomendas :as encomendas]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.relatorios :as rel]))

(defn- top-30-dias
  "Mais vendidos dos últimos 30 dias, em cache por 60 s (consulta pesada)."
  [db hoje]
  (pg/com-cache db [:top-30 hoje] 60000 #(rel/top-produtos db (formato/somar-dias hoje -29) hoje 5)))

(defn dados
  "Dados do painel de `hoje` para o usuário `u` da sessão. A reposição é a da
  loja da sessão, ou a da rede inteira para o admin, que também vê a outbox."
  [db u hoje]
  (let [balcao (rel/balcao db hoje hoje)
        ifood (rel/ifood db hoje hoje)
        admin (usuario/admin? u)]
    {:hoje hoje
     :hoje_texto (formato/dia-extenso hoje)
     :balcao balcao
     :ifood ifood
     :indicadores (relatorio/indicadores balcao ifood)
     :caixa (when-let [t (:terminal_id u)] (caixa/aberto db t))
     :caixas_abertos (caixa/abertos db)
     :lojas (lojas/vendas-hoje db)
     :pedidos_em_andamento (rel/pedidos-em-andamento db)
     :encomendas_hoje (encomendas/do-dia db hoje)
     :encomendas_amanha (encomendas/do-dia db (formato/somar-dias hoje 1))
     :estoque_baixo (estoque/abaixo-do-minimo db (when-not admin (:loja_atual_id u)))
     :top (top-30-dias db hoje)
     :outbox (when admin (outbox/situacao db))}))
