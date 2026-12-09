;; padaria.caixa-test — dinheiro (BigDecimal), regras do PDV, PIX e QR Code.
(ns padaria.caixa-test
  (:require [clojure.string :as str]
            [padaria.dinheiro :as d]
            [padaria.model.venda :as venda]
            [padaria.pix :as pix]
            [padaria.qrcode :as qrcode]
            [padaria.teste :refer [verificar]]
            [padaria.view.caixa :as view]))

(def ^:private catalogo
  {1 {:id 1 :nome "Pão francês" :preco "0.90" :estoque 100}
   2 {:id 2 :nome "Café" :preco "5.00" :estoque 10}})

(defn- testar-dinheiro []
  (verificar "normaliza vírgula e casas" ["4.50" "1234.00" nil] [(d/normalizar "4,5") (d/normalizar "1234") (d/normalizar "1.234,50")])
  (verificar "soma exata sem erro de ponto flutuante" "0.30" (d/somar "0.10" "0.20"))
  (verificar "soma sem argumentos é zero" "0.00" (d/somar))
  (verificar "multiplica por quantidade" "10.80" (d/multiplicar "0.90" 12))
  (verificar "divide com HALF_UP e protege divisão por zero" ["3.33" "0.00"] [(d/dividir "10" 3) (d/dividir "10" 0)])
  (verificar "percentual com uma casa" ["33.3" "0.0"] [(d/percentual "1" "3") (d/percentual "1" "0")])
  (verificar "aplica percentual" ["1.80" "1.25"] [(d/aplicar-percentual "18.00" "10") (d/aplicar-percentual "10" "12,5")])
  (verificar "decimal com vírgula para CSV" "1234,50" (d/decimal-br "1234.5")))

(defn- testar-itens []
  (verificar "quantidades dos campos q_<id>" {1 10 2 2}
             (venda/quantidades {:q_1 "10" :q_2 " 2 " :q_3 "0" :q_4 "x" :forma "pix" :q_ "1"}))
  (verificar "desconto em valor e percentual" [{:valor "2.00"} {:valor "1.80"} {:valor "0.00"}]
             [(venda/desconto "2,00" "18.00") (venda/desconto "10%" "18.00") (venda/desconto "" "18.00")])
  (verificar "desconto maior que o subtotal é erro" true
             (contains? (venda/desconto "20" "18.00") :erro)))

(defn- testar-liquidacao []
  (let [r (venda/montar {:q_1 "10" :q_2 "2" :desconto "10%" :forma "dinheiro" :recebido "50"} catalogo)]
    (verificar "dinheiro calcula total e troco"
               {:subtotal "19.00" :desconto "1.90" :total "17.10" :status "PAGA" :recebido "50.00" :troco "32.90"}
               (select-keys (:venda r) [:subtotal :desconto :total :status :recebido :troco]))
    (verificar "preço vem do catálogo, não do formulário" "0.90" (get-in r [:venda :itens 0 :preco_unitario])))
  (verificar "dinheiro sem valor recebido assume o exato" "0.00"
             (get-in (venda/montar {:q_2 "1" :forma "dinheiro" :recebido ""} catalogo) [:venda :troco]))
  (verificar "PIX fica pendente" "PENDENTE" (get-in (venda/montar {:q_2 "1" :forma "pix"} catalogo) [:venda :status]))
  (verificar "cartão entra como pago" ["PAGA" "PAGA"]
             [(get-in (venda/montar {:q_2 "1" :forma "debito"} catalogo) [:venda :status])
              (get-in (venda/montar {:q_2 "1" :forma "credito"} catalogo) [:venda :status])])
  (verificar "recebido menor que o total" {:recebido "O valor recebido é menor que o total."}
             (:erros (venda/montar {:q_2 "1" :forma "dinheiro" :recebido "4"} catalogo)))
  (verificar "sem itens e sem forma" #{:itens :forma}
             (into #{} (keys (:erros (venda/montar {:forma "cheque"} catalogo)))))
  (verificar "produto fora do catálogo" true
             (str/includes? (get-in (venda/montar {:q_99 "1" :forma "pix"} catalogo) [:erros :itens]) "catálogo")))

(defn- testar-fechamento []
  (let [f (venda/fechamento {:fundo "100" :totais [{:forma "dinheiro" :n 2 :total "30.00"} {:forma "pix" :n 1 :total "7.00"}]
                             :movimentos [{:tipo "sangria" :valor "20.00"} {:tipo "suprimento" :valor "5.00"}]
                             :contado "112.50"})]
    (verificar "esperado = fundo + dinheiro + suprimentos - sangrias" "115.00" (:esperado_dinheiro f))
    (verificar "diferença negativa é falta" "-2.50" (:diferenca f))
    (verificar "total vendido soma todas as formas" "37.00" (:total_vendas f))
    (verificar "todas as formas aparecem, com zero" [["dinheiro" 2] ["debito" 0] ["credito" 0] ["pix" 1]]
               (mapv (juxt :forma :n) (:formas f))))
  (verificar "sem contagem não há diferença" false
             (contains? (venda/fechamento {:fundo "0" :totais [] :movimentos []}) :diferenca)))

(defn- testar-pix []
  (verificar "CRC16-CCITT-FALSE de referência" "29B1" (format "%04X" (pix/crc16 "123456789")))
  (verificar "xor aritmético" [6 0 65535] [(pix/xor 5 3) (pix/xor 7 7) (pix/xor 0 65535)])
  (verificar "ascii remove acentos e corta" "Pao de acucar" (pix/ascii "Pão de açúcar™" 13))
  (verificar "txid só alfanumérico" "PDV42" (pix/txid "PDV-" 42))
  (let [p (pix/payload {:chave "pix@padaria.local" :nome "Padaria São João" :cidade "São Paulo" :valor "12.50" :txid "PDV7"})]
    (verificar "payload começa pelo formato e GUI do PIX" true
               (str/starts-with? p "00020101021226390014br.gov.bcb.pix0117pix@padaria.local"))
    (verificar "valor, país, nome e cidade sem acento" true
               (str/includes? p "540512.505802BR5916PADARIA SAO JOAO6009SAO PAULO"))
    (verificar "txid no campo 62/05" true (str/includes? p "62080504PDV76304"))
    (verificar "CRC confere" true (pix/crc-valido? p))
    (verificar "CRC adulterado não confere" false (pix/crc-valido? (str (subs p 0 (- (count p) 1)) "0")))))

(defn- testar-qr []
  (let [q (qrcode/gerar "PADARIA")]
    (verificar "QR versão 1 com margem: 21 + 8 módulos" 29 (:tamanho q))
    (verificar "primeiro trecho é o canto do padrão de posição" true (str/starts-with? (:caminho q) "M4 4h7v1h-7z"))
    (verificar "SVG sem texto do usuário" true (str/includes? (qrcode/svg q) "viewBox=\"0 0 29 29\""))))

(defn- testar-views []
  (let [html (view/venda {:id 1 :nome "Bia" :papel "atendente"}
                         {:venda {:id 5 :status "PAGA" :forma_nome "Dinheiro" :operador "<b>Ana</b>" :criado_em "2026-12-09T18:00:00Z"
                                  :itens [{:nome "Pão <script>" :quantidade 2 :preco_unitario "0.90" :total "1.80"}]
                                  :subtotal "1.80" :desconto "0.00" :total "1.80" :recebido "2.00" :troco "0.20"}
                          :pix nil :pode_cancelar false})]
    (verificar "cupom escapa nomes" [false true]
               [(str/includes? html "Pão <script>") (str/includes? html "Pão &lt;script&gt;")])
    (verificar "cupom mostra troco" true (str/includes? html "Troco"))
    (verificar "sem permissão não mostra cancelar" false (str/includes? html "/cancelar"))))

(defn testar
  "Executa os casos do caixa."
  []
  (testar-dinheiro)
  (testar-itens)
  (testar-liquidacao)
  (testar-fechamento)
  (testar-pix)
  (testar-qr)
  (testar-views))
