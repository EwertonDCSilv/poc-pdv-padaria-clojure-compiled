;; bakery.util.qrcode — QR Code com o zxing (com.google.zxing:core) pela ponte JVM.
;;
;; O zxing devolve um BitMatrix (handle Java); como arrays e coleções Java não
;; atravessam a ponte, a matriz é lida célula a célula com .get e vira um
;; caminho SVG ("d") por linhas contínuas de módulos escuros. O SVG final é
;; montado pela view (HTML) ou pelo React, nunca a partir de texto do usuário.
(ns bakery.util.qrcode
  (:require [clojure.string :as str])
  (:import (com.google.zxing BarcodeFormat)
           (com.google.zxing.qrcode QRCodeWriter)))

(def ^:private writer (delay (QRCodeWriter.)))

(defn- line-chunks
  "Segmentos \"Mx yhNv1h-Nz\" dos módulos escuros contínuos da linha `y`."
  [hq width y]
  (loop [x 0 start nil acc []]
    (let [dark (and (< x width) (.get hq x y))]
      (cond
        (and dark (nil? start)) (recur (inc x) x acc)
        dark (recur (inc x) start acc)
        start (let [n (- x start)
                     acc (conj acc (str "M" start " " y "h" n "v1h-" n "z"))]
                 (if (< x width) (recur (inc x) nil acc) acc))
        (< x width) (recur (inc x) nil acc)
        :else acc))))

(defn generate
  "QR Code de `text`: {:size n :path \"M...\"}, com n módulos por lado
  (inclui a margem silenciosa de 4 módulos)."
  [text]
  (let [m (.encode @writer text BarcodeFormat/QR_CODE 0 0)
        n (.getWidth m)]
    {:size n
     :path (str/join "" (mapcat #(line-chunks m n %) (range n)))}))

(defn svg
  "Documento SVG do QR (para a página HTML sem JavaScript)."
  [{:keys [size path]}]
  (str "<svg class=\"qr\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " size " " size "\""
       " shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"QR Code do PIX\">"
       "<rect width=\"" size "\" height=\"" size "\" fill=\"#fff\"/>"
       "<path fill=\"#000\" d=\"" path "\"/></svg>"))
