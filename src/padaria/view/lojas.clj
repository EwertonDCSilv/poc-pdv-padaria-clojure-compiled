;; padaria.view.lojas — lojas e terminais em HTML (sem JavaScript).
(ns padaria.view.lojas
  (:require [clojure.string :as str]
            [padaria.view.componentes :as c]
            [padaria.view.layout :refer [h pagina]]))

(defn- terminal-html
  [t]
  [(h (:nome t))
   (cond (not (:ativo t)) "desativado" (:caixa_aberto t) "caixa aberto" :else "livre")
   (if (:ativo t)
     (c/form-post (str "/terminais/" (:id t) "/desativar") (c/botao "Desativar" "perigo")
                  "Desativar este terminal?")
     "")])

(defn- horario
  [l]
  (when (or (:abre l) (:fecha l))
    (str (or (:abre l) "?") "–" (or (:fecha l) "?"))))

(defn- loja-html
  [l]
  (c/painel (str (:nome l) " · " (:cidade l) (if (:cnpj l) (str " · CNPJ " (:cnpj_formatado l)) ""))
            (str "<p>" (h (str/join " · " (remove nil? [(str "Região " (:regiao l)) (:endereco l) (horario l) (:fuso l)])))
                 "</p>"
                 (c/tabela ["TERMINAL" "SITUAÇÃO" "AÇÕES"] (map terminal-html (:terminais l)) "Nenhum terminal.")
                 (c/form-post (str "/lojas/" (:id l) "/terminais")
                              (str "<label for=\"terminal-" (:id l) "\">Novo terminal</label>"
                                   "<input id=\"terminal-" (:id l) "\" name=\"nome\" maxlength=\"40\" required>"
                                   "<p>" (c/botao "Adicionar terminal" "sec") "</p>")))))

(defn lista
  "Lojas com seus terminais e o formulário de nova loja."
  [usuario {:keys [lojas regioes fusos campos erros mensagem alerta]}]
  (pagina usuario "Lojas"
          (str (c/aviso mensagem alerta)
               (c/cabecalho "Lojas e terminais" "Cada terminal é um caixa físico, com o próprio caixa aberto.")
               (str/join "" (map loja-html lojas))
               (c/form-post "/lojas"
                            (str "<h3>Nova loja</h3>"
                                 (c/campo {:nome "nome" :rotulo "Nome" :valor (:nome campos) :erro (:nome erros)
                                           :attrs "maxlength=\"80\" required"})
                                 (c/campo {:nome "cnpj" :rotulo "CNPJ (opcional)" :valor (:cnpj campos) :erro (:cnpj erros)
                                           :attrs "inputmode=\"numeric\""})
                                 (c/campo {:nome "cidade" :rotulo "Cidade" :valor (:cidade campos) :erro (:cidade erros)})
                                 (c/campo {:nome "regiao" :rotulo "Região" :valor (:regiao campos) :erro (:regiao erros)
                                           :attrs (str "maxlength=\"60\" list=\"regioes\" placeholder=\"Sem região\"")})
                                 "<datalist id=\"regioes\">"
                                 (str/join "" (map #(str "<option value=\"" (h %) "\">") regioes))
                                 "</datalist>"
                                 (c/campo {:nome "endereco" :rotulo "Endereço (opcional)" :valor (:endereco campos)
                                           :erro (:endereco erros) :attrs "maxlength=\"160\""})
                                 (c/selecao {:nome "fuso" :rotulo "Fuso horário" :valor (or (:fuso campos) "America/Sao_Paulo")
                                             :erro (:fuso erros) :opcoes (map (juxt :valor :rotulo) fusos)})
                                 (c/campo {:nome "abre" :rotulo "Abre às (opcional)" :valor (:abre campos) :erro (:abre erros)
                                           :tipo "time"})
                                 (c/campo {:nome "fecha" :rotulo "Fecha às (opcional)" :valor (:fecha campos) :erro (:fecha erros)
                                           :tipo "time"})
                                 "<p>" (c/botao "Cadastrar loja") "</p>")
                            nil "form-card"))))
