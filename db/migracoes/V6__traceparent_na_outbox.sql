-- V6: contexto W3C na outbox.
-- O web grava o traceparent da requisição que criou a mensagem; o
-- padaria-tarefas continua o trace no relay e o envia como header Kafka.
ALTER TABLE outbox ADD COLUMN IF NOT EXISTS traceparent VARCHAR(55);
