;; padaria.controller.gestao — painel do dia, relatórios (com CSV e resumo por
;; e-mail), trilha de auditoria e troca da própria senha (HTTP). Os dados e as
;; gravações vêm de padaria.services.painel, .relatorios e .usuarios.
(ns padaria.controller.gestao
  (:require [padaria.controller.usuarios :as usuarios]
            [padaria.util.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.model.relatorio :as relatorio]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.relatorios :as rel]
            [padaria.services.painel :as painel]
            [padaria.services.relatorios :as relatorios]
            [padaria.services.usuarios :as servico-usuarios]
            [padaria.view.gestao :as view]))

(def mensagens
  {"resumo" "Resumo do dia enfileirado; o padaria-tarefas envia o e-mail ao gerente."
   "senha" "Senha alterada. As outras sessões da sua conta foram encerradas."})

(defn- com-mensagem
  [dados req]
  (let [m (get-in req [:query :msg])]
    (assoc dados :msg m :mensagem (get mensagens m))))

(defn painel
  "GET /painel — o dia da padaria num relance."
  [req]
  (let [dados (painel/dados (:db req) (:usuario req) (formato/hoje))]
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
  (relatorios/enviar-resumo! (:db req) (:usuario req) (:gerente-email (:config req)) (formato/hoje))
  (resp/redirecionar "/relatorios?msg=resumo"))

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

(defn trocar-senha
  "POST /conta/senha (atual, nova, confirmacao)"
  [req]
  (let [r (servico-usuarios/trocar-senha! (:db req) (:usuario req) (:form req)
                                          (get-in req [:cookies usuarios/cookie-sessao]))]
    (if (= :trocada r)
      (resp/redirecionar "/conta?msg=senha")
      (pagina-conta req 422 {:erros (:erros r)}))))
