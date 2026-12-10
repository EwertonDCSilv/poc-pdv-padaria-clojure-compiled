;; padaria.view.promocoes — promoções do PDV em HTML (sem JavaScript).
(ns padaria.view.promocoes
  (:require [padaria.view.componentes :as c]
            [padaria.view.layout :refer [h pagina]]))

(defn- linha
  [p]
  [(h (:nome p)) (h (:regra p)) (h (or (:produto p) (:categoria p) "Venda toda"))
   (cond (not (:ativa p)) "desativada" (:vigente_agora p) "valendo agora" :else "fora do horário ou da vigência")
   (c/form-post (str "/promocoes/" (:id p) "/alternar") (c/botao (if (:ativa p) "Desativar" "Ativar") "sec"))])

(defn lista
  "Promoções cadastradas e o formulário de nova promoção."
  [usuario {:keys [promocoes produtos categorias tipos campos erros mensagem]}]
  (pagina usuario "Promoções"
          (str (c/aviso mensagem)
               (c/cabecalho "Promoções" "O PDV aplica sozinho a promoção de maior desconto em cada item.")
               (c/painel "Cadastradas" (c/tabela ["NOME" "REGRA" "VALE PARA" "SITUAÇÃO" "AÇÕES"]
                                                 (map linha promocoes) "Nenhuma promoção cadastrada."))
               (c/form-post "/promocoes"
                            (str "<h3>Nova promoção</h3>"
                                 (c/campo {:nome "nome" :rotulo "Nome" :valor (:nome campos) :erro (:nome erros)
                                           :attrs "maxlength=\"80\" required"})
                                 (c/selecao {:nome "tipo" :rotulo "Tipo" :valor (:tipo campos) :erro (:tipo erros)
                                             :opcoes (map (fn [t] [(:valor t) (:rotulo t)]) tipos)})
                                 (c/selecao {:nome "produto_id" :rotulo "Produto" :valor (str (:produto_id campos))
                                             :erro (:produto_id erros)
                                             :opcoes (cons ["" "—"] (map (fn [p] [(str (:id p)) (:nome p)]) produtos))})
                                 (c/campo {:nome "leve" :rotulo "Leve (leve X, pague Y)" :valor (:leve campos) :erro (:leve erros)})
                                 (c/campo {:nome "pague" :rotulo "Pague" :valor (:pague campos) :erro (:pague erros)})
                                 (c/selecao {:nome "categoria" :rotulo "Categoria (desconto por horário)"
                                             :valor (:categoria campos)
                                             :opcoes (cons ["" "—"] (map (fn [x] [x x]) categorias))})
                                 (c/campo {:nome "percentual" :rotulo "Desconto (%)" :valor (:percentual campos)
                                           :erro (:percentual erros)})
                                 (c/campo {:nome "hora_inicio" :rotulo "Das (hora)" :valor (:hora_inicio campos)
                                           :erro (:hora_inicio erros)})
                                 (c/campo {:nome "hora_fim" :rotulo "Até (hora)" :valor (:hora_fim campos)
                                           :erro (:hora_fim erros)})
                                 (c/campo {:nome "inicio" :rotulo "Início da vigência" :tipo "date" :valor (:inicio campos)
                                           :erro (:inicio erros)})
                                 (c/campo {:nome "fim" :rotulo "Fim da vigência" :tipo "date" :valor (:fim campos)
                                           :erro (:fim erros)})
                                 "<p>" (c/botao "Criar promoção") "</p>")
                            nil "form-card"))))
