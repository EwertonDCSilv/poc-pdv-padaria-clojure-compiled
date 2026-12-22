;; padaria.controller.gestao — painel do dia, relatórios (com CSV e resumo por
;; e-mail), trilha de auditoria e troca da própria senha.
(ns padaria.controller.gestao
  (:require [clojure.string :as str]
            [padaria.controller.usuarios :as usuarios]
            [padaria.db.postgres :as pg]
            [padaria.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.model.relatorio :as relatorio]
            [padaria.model.usuario :as usuario]
            [padaria.relatorios :as relatorios]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.caixa :as caixa]
            [padaria.repository.encomendas :as encomendas]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.relatorios :as rel]
            [padaria.repository.usuarios :as repo-usuarios]
            [padaria.view.gestao :as view]))

(def mensagens
  {"resumo" "Resumo do dia enfileirado; o padaria-tarefas envia o e-mail ao gerente."
   "senha" "Senha alterada. As outras sessões da sua conta foram encerradas."})

(defn- com-mensagem
  [dados req]
  (let [m (get-in req [:query :msg])]
    (assoc dados :msg m :mensagem (get mensagens m))))

(defn- top-30-dias
  "Mais vendidos dos últimos 30 dias, em cache por 60 s (consulta pesada)."
  [db hoje]
  (pg/com-cache db [:top-30 hoje] 60000 #(rel/top-produtos db (formato/somar-dias hoje -29) hoje 5)))

(defn painel
  "GET /painel — o dia da padaria num relance."
  [req]
  (let [db (:db req)
        hoje (formato/hoje)
        balcao (rel/balcao db hoje hoje)
        ifood (rel/ifood db hoje hoje)
        dados {:hoje hoje
               :hoje_texto (formato/dia-extenso hoje)
               :balcao balcao
               :ifood ifood
               :indicadores (relatorio/indicadores balcao ifood)
               :caixa (when-let [t (:terminal_id (:usuario req))] (caixa/aberto db t))
               :caixas_abertos (caixa/abertos db)
               :lojas (lojas/vendas-hoje db)
               :pedidos_em_andamento (rel/pedidos-em-andamento db)
               :encomendas_hoje (encomendas/do-dia db hoje)
               :encomendas_amanha (encomendas/do-dia db (formato/somar-dias hoje 1))
               :estoque_baixo (estoque/abaixo-do-minimo db (when-not (usuario/admin? (:usuario req))
                                                             (get-in req [:usuario :loja_atual_id])))
               :top (top-30-dias db hoje)
               :outbox (when (usuario/admin? (:usuario req)) (outbox/situacao db))}]
    (resp/pagina req 200 "painel" dados #(view/painel (:usuario req) dados))))

(defn relatorios
  "GET /relatorios?de=&ate= (admin)"
  [req]
  (let [{:keys [de ate]} (relatorio/periodo (:query req) (formato/hoje))
        dados (com-mensagem (relatorios/periodo (:db req) de ate) req)]
    (resp/pagina req 200 "relatorios" dados #(view/relatorios (:usuario req) dados))))

(defn vendas-csv
  "GET /relatorios/vendas.csv?de=&ate= (admin) — download para planilha."
  [req]
  (let [{:keys [de ate]} (relatorio/periodo (:query req) (formato/hoje))]
    {:status 200
     :headers {:content-type "text/csv; charset=utf-8"
               :content-disposition (str "attachment; filename=\"vendas-" de "-a-" ate ".csv\"")
               :cache-control "no-store"}
     :body (relatorio/csv-vendas (rel/vendas-detalhadas (:db req) de ate))}))

(defn enviar-resumo
  "POST /relatorios/resumo (admin) — enfileira o resumo de hoje por e-mail."
  [req]
  (let [db (:db req)
        {:keys [assunto corpo]} (relatorios/resumo-do-dia db (formato/hoje))]
    (pg/transacao db (fn [tx]
                       (outbox/email! tx (:gerente-email (:config req)) assunto corpo)
                       (aud/registrar! tx (:usuario req) "relatorio.resumo" nil nil assunto)))
    (resp/redirecionar "/relatorios?msg=resumo")))

(defn auditoria
  "GET /auditoria?acao=&usuario= (admin)"
  [req]
  (let [filtro {:acao (get-in req [:query :acao] "") :usuario (get-in req [:query :usuario] "")}
        dados (assoc filtro :registros (aud/listar (:db req) filtro) :acoes (aud/acoes (:db req)))]
    (resp/pagina req 200 "auditoria" dados #(view/auditoria (:usuario req) dados))))

(defn- pagina-conta
  [req status extra]
  (let [dados (com-mensagem (merge {:conta (select-keys (:usuario req) [:nome :email :papel]) :erros {}} extra) req)]
    (resp/pagina req status "conta" dados #(view/conta (:usuario req) dados))))

(defn conta
  "GET /conta"
  [req]
  (pagina-conta req 200 {}))

(defn- erros-senha
  [db u {:keys [atual nova confirmacao]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:atual (when-not (repo-usuarios/autenticar db (:email u) (str atual)) "Senha atual incorreta.")]
           [:nova (when (< (count (str nova)) 8) "A nova senha precisa de pelo menos 8 caracteres.")]
           [:confirmacao (when-not (= nova confirmacao) "A confirmação não confere.")]]))

(defn trocar-senha
  "POST /conta/senha (atual, nova, confirmacao)"
  [req]
  (let [db (:db req)
        u (:usuario req)
        erros (erros-senha db u (:form req))]
    (if (seq erros)
      (pagina-conta req 422 {:erros erros})
      (do (pg/transacao db (fn [tx]
                             (repo-usuarios/trocar-senha! tx (:id u) (get-in req [:form :nova])
                                                          (get-in req [:cookies usuarios/cookie-sessao]))
                             (aud/registrar! tx u "usuario.senha" "usuario" (:id u) "troca da própria senha")))
          (resp/redirecionar "/conta?msg=senha")))))
