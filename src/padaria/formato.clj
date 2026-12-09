;; padaria.formato — formatação pt-BR com java.text e java.time pela ponte JVM.
;;
;; Valores monetários circulam como strings decimais ("4.50"); aqui viram
;; BigDecimal só para formatar. Datas vêm do banco como ISO-8601 em UTC.
(ns padaria.formato
  (:import (java.math BigDecimal)
           (java.text NumberFormat)
           (java.time Instant ZoneId)
           (java.time.format DateTimeFormatter)
           (java.time.temporal ChronoUnit)
           (java.util Locale)))

(def ^:private fuso (atom nil))
(def ^:private moeda-fmt (atom nil))
(def ^:private data-fmt (atom nil))

(defn- zona [] (or @fuso (reset! fuso (ZoneId/of "America/Sao_Paulo"))))

(defn moeda
  "\"1234.5\" -> \"R$ 1.234,50\" (NumberFormat pt-BR)."
  [valor]
  (let [nf (or @moeda-fmt
               (reset! moeda-fmt (NumberFormat/getCurrencyInstance (Locale/of "pt" "BR"))))]
    (.format nf (BigDecimal. (str valor)))))

(defn data-hora
  "Instante ISO-8601 (\"2026-12-09T18:00:00Z\") em \"09/12/2026 15:00\" no
  fuso de São Paulo."
  [iso]
  (let [f (or @data-fmt (reset! data-fmt (DateTimeFormatter/ofPattern "dd/MM/yyyy HH:mm")))]
    (.format f (.atZone (Instant/parse iso) (zona)))))

(defn minutos-desde
  "Minutos inteiros entre o instante ISO `iso` e agora."
  [iso]
  (.between ChronoUnit/MINUTES (Instant/parse iso) (Instant/now)))

(defn agora-iso
  "Instante atual com offset de São Paulo (ISO-8601), ex. 2026-12-09T15:00:00-03:00."
  []
  (.format DateTimeFormatter/ISO_OFFSET_DATE_TIME
           (.truncatedTo (.atZone (Instant/now) (zona)) ChronoUnit/SECONDS)))
