;; bakery.util.format — formatação pt-BR com java.text e java.time pela ponte JVM.
;;
;; Valores monetários circulam como strings decimais ("4.50"); aqui viram
;; BigDecimal só para formatar. Datas vêm do banco como ISO-8601 em UTC.
(ns bakery.util.format
  (:import (java.math BigDecimal)
           (java.text NumberFormat)
           (java.time Instant LocalDate LocalDateTime ZoneId)
           (java.time.format DateTimeFormatter)
           (java.time.temporal ChronoUnit)
           (java.util Locale)))

(def ^:private timezone (atom nil))
(def ^:private currency-fmt (atom nil))
(def ^:private data-fmt (atom nil))
(def ^:private local-fmt (delay (DateTimeFormatter/ofPattern "yyyy-MM-dd'T'HH:mm")))
(def ^:private day-fmt (delay (DateTimeFormatter/ofPattern "EEEE, dd/MM" (Locale/of "pt" "BR"))))

(defn- zone [] (or @timezone (reset! timezone (ZoneId/of "America/Sao_Paulo"))))

(defn currency
  "\"1234.5\" -> \"R$ 1.234,50\" (NumberFormat pt-BR)."
  [value]
  (let [nf (or @currency-fmt
               (reset! currency-fmt (NumberFormat/getCurrencyInstance (Locale/of "pt" "BR"))))]
    (.format nf (BigDecimal. (str value)))))

(defn date-time
  "Instante ISO-8601 (\"2026-12-09T18:00:00Z\") em \"09/12/2026 15:00\" no
  fuso de São Paulo."
  [iso]
  (let [f (or @data-fmt (reset! data-fmt (DateTimeFormatter/ofPattern "dd/MM/yyyy HH:mm")))]
    (.format f (.atZone (Instant/parse iso) (zone)))))

(defn minutes-since
  "Minutos inteiros entre o instante ISO `iso` e agora."
  [iso]
  (.between ChronoUnit/MINUTES (Instant/parse iso) (Instant/now)))

(defn now-iso
  "Instante atual com offset de São Paulo (ISO-8601), ex. 2026-12-09T15:00:00-03:00."
  []
  (.format DateTimeFormatter/ISO_OFFSET_DATE_TIME
           (.truncatedTo (.atZone (Instant/now) (zone)) ChronoUnit/SECONDS)))

(defn local-now
  "Data e hora locais de São Paulo, sem segundos: \"2026-12-09T15:00\"."
  []
  (.format @local-fmt (LocalDateTime/now (zone))))

(defn today
  "Data local de São Paulo: \"2026-12-09\"."
  []
  (str (LocalDate/now (zone))))

(defn add-days
  "\"2026-12-31\" + 1 -> \"2027-01-01\" (n pode ser negativo)."
  [day n]
  (str (.plusDays (LocalDate/parse day) n)))

(defn local-hour
  "Hora atual de São Paulo (0-23)."
  []
  (.getHour (LocalDateTime/now (zone))))

(defn local-date-time
  "\"2026-12-10T14:30\" -> \"10/12/2026 14:30\"."
  [local]
  (let [[_ a m d hour] (re-matches #"(\d{4})-(\d{2})-(\d{2})T(\d{2}:\d{2}).*" (str local))]
    (if a (str d "/" m "/" a " " hour) (str local))))

(defn long-date
  "\"2026-12-10\" -> \"quinta-feira, 10/12\" (java.time com Locale pt-BR)."
  [day]
  (.format @day-fmt (LocalDate/parse day)))

(defn day-label
  "Nome amigável do dia `day` em relação a `today`: Hoje, Amanhã, Ontem ou
  \"quinta-feira, 10/12\" (java.time com Locale pt-BR)."
  [today day]
  (cond
    (= day today) "Hoje"
    (= day (add-days today 1)) "Amanhã"
    (= day (add-days today -1)) "Ontem"
    :else (long-date day)))
