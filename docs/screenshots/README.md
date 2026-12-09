# Capturas de demonstração

Capturas reais do ambiente local da POC, feitas no Chrome com a conta de
demonstração. As imagens não incluem senha preenchida nem token de sessão.

- Os nomes, categorias e preços dos cinco produtos foram conferidos contra o
  [seed público do banco](../../db/init.sql).
- Os clientes e endereços mostrados foram conferidos contra as listas fixas
  de dados fictícios do [simulador de pedidos](../../src/padaria/ifood.clj).
- Os itens e preços do pedido detalhado também correspondem ao seed. Totais,
  horários, identificadores e saldos são resultados da execução local de testes.

As páginas foram capturadas por navegação normal, com dados entregues pelo
backend; os registros existentes não foram alterados para produzir as imagens.

| Arquivo | Tela |
|---|---|
| `login.png` | Login com os campos vazios |
| `produtos.png` | Catálogo e resumo de estoque |
| `pedidos.png` | Pedidos de demonstração com filtro RECEBIDO |
| `pedido-detalhe.png` | Pedido confirmado, itens e ações disponíveis |
| `produtos-mobile.png` | Catálogo no celular |

O viewport desktop é 1440 × 1000 e o mobile é 390 × 844. As capturas incluem
a página inteira, por isso a altura de alguns arquivos é maior que a janela.
