# Tasks 005 — Liberación de stock

- [ ] T1. Crear `V4__add_stock_release.sql`, ampliar `ReservationStatus` y `StockReservation` (RF-6, RF-11). Done when: `./mvnw -q test` valida el esquema.
- [ ] T2. Agregar `Product.release(int)` y `findByIdForUpdate` (RF-3, RF-7). Done when: tests de producto cubren stock nulo y suma.
- [ ] T3. Implementar `StockReleaseMessage`, reader y `StockReleaseService` (RF-2–RF-8, RF-12). Done when: reservada libera, ya liberada/rechazada no tocan stock.
- [ ] T4. Implementar `StockReleaseListener`, reintentos y DLQ (RF-1, RF-9, RF-10). Done when: 5 fallos terminan en `stock.release.dlq`.
- [ ] T5. Completar pruebas y `./mvnw verify` con cobertura ≥ 90 % (RF-13, RF-14). Done when: verify en verde.
