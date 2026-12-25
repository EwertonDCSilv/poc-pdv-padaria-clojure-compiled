-- V7: endereço do cliente nas falhas de login.
-- Preenchido só quando o web confia no proxy (PADARIA_CONFIAR_PROXY), que
-- envia X-Real-IP. Permite limitar tentativas por IP além do e-mail.
ALTER TABLE login_falhas ADD COLUMN IF NOT EXISTS ip VARCHAR(45);
CREATE INDEX IF NOT EXISTS login_falhas_ip ON login_falhas (ip, criado_em) WHERE ip IS NOT NULL;
