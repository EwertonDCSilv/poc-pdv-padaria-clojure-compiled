;; padaria.util.formato — formatação pt-BR com java.text e java.time pela ponte JVM.
;;
;; Valores monetários circulam como strings decimais ("4.50"); aqui viram
;; BigDecimal só para formatar. Datas vêm do banco como ISO-8601 em UTC.
(ns padaria.util.formato
  (:import (java.math BigDecimal)
           (java.text NumberFormat)
           (java.time Instant LocalDate LocalDateTime ZoneId)
           (java.time.format DateTimeFormatter)
           (java.time.temporal ChronoUnit)
           (java.util Locale)))

(def ^:private fuso (atom nil))
(def ^:private moeda-fmt (atom nil))
(def ^:private data-fmt (atom nil))
(def ^:private local-fmt (delay (DateTimeFormatter/ofPattern "yyyy-MM-dd'T'HH:mm")))
(def ^:private dia-fmt (delay (DateTimeFormatter/ofPattern "EEEE, dd/MM" (Locale/of "pt" "BR"))))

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

(defn agora-local
  "Data e hora locais de São Paulo, sem segundos: \"2026-12-09T15:00\"."
  []
  (.format @local-fmt (LocalDateTime/now (zona))))

(defn hoje
  "Data local de São Paulo: \"2026-12-09\"."
  []
  (str (LocalDate/now (zona))))

(defn somar-dias
  "\"2026-12-31\" + 1 -> \"2027-01-01\" (n pode ser negativo)."
  [dia n]
  (str (.plusDays (LocalDate/parse dia) n)))

(defn hora-local
  "Hora atual de São Paulo (0-23)."
  []
  (.getHour (LocalDateTime/now (zona))))

(defn data-hora-local
  "\"2026-12-10T14:30\" -> \"10/12/2026 14:30\"."
  [local]
  (let [[_ a m d hora] (re-matches #"(\d{4})-(\d{2})-(\d{2})T(\d{2}:\d{2}).*" (str local))]
    (if a (str d "/" m "/" a " " hora) (str local))))

(defn dia-extenso
  "\"2026-12-10\" -> \"quinta-feira, 10/12\" (java.time com Locale pt-BR)."
  [dia]
  (.format @dia-fmt (LocalDate/parse dia)))

(defn rotulo-dia
  "Nome amigável do dia `dia` em relação a `hoje`: Hoje, Amanhã, Ontem ou
  \"quinta-feira, 10/12\" (java.time com Locale pt-BR)."
  [hoje dia]
  (cond
    (= dia hoje) "Hoje"
    (= dia (somar-dias hoje 1)) "Amanhã"
    (= dia (somar-dias hoje -1)) "Ontem"
    :else (dia-extenso dia)))
