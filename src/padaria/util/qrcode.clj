;; padaria.util.qrcode — QR Code com o zxing (com.google.zxing:core) pela ponte JVM.
;;
;; O zxing devolve um BitMatrix (handle Java); como arrays e coleções Java não
;; atravessam a ponte, a matriz é lida célula a célula com .get e vira um
;; caminho SVG ("d") por linhas contínuas de módulos escuros. O SVG final é
;; montado pela view (HTML) ou pelo React, nunca a partir de texto do usuário.
(ns padaria.util.qrcode
  (:require [clojure.string :as str])
  (:import (com.google.zxing BarcodeFormat)
           (com.google.zxing.qrcode QRCodeWriter)))

(def ^:private escritor (delay (QRCodeWriter.)))

(defn- trechos-da-linha
  "Segmentos \"Mx yhNv1h-Nz\" dos módulos escuros contínuos da linha `y`."
  [matriz largura y]
  (loop [x 0 inicio nil acc []]
    (let [escuro (and (< x largura) (.get matriz x y))]
      (cond
        (and escuro (nil? inicio)) (recur (inc x) x acc)
        escuro (recur (inc x) inicio acc)
        inicio (let [n (- x inicio)
                     acc (conj acc (str "M" inicio " " y "h" n "v1h-" n "z"))]
                 (if (< x largura) (recur (inc x) nil acc) acc))
        (< x largura) (recur (inc x) nil acc)
        :else acc))))

(defn gerar
  "QR Code de `texto`: {:tamanho n :caminho \"M...\"}, com n módulos por lado
  (inclui a margem silenciosa de 4 módulos)."
  [texto]
  (let [m (.encode @escritor texto BarcodeFormat/QR_CODE 0 0)
        n (.getWidth m)]
    {:tamanho n
     :caminho (str/join "" (mapcat #(trechos-da-linha m n %) (range n)))}))

(defn svg
  "Documento SVG do QR (para a página HTML sem JavaScript)."
  [{:keys [tamanho caminho]}]
  (str "<svg class=\"qr\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " tamanho " " tamanho "\""
       " shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"QR Code do PIX\">"
       "<rect width=\"" tamanho "\" height=\"" tamanho "\" fill=\"#fff\"/>"
       "<path fill=\"#000\" d=\"" caminho "\"/></svg>"))
