# Tasks 006 — Filtro de publicaciones por vendedor

Ordenadas por dependencia. Cada tarea es de 20–30 minutos y termina en algo verificable.

- [x] T1. Agregar `findPublishedBySeller(stage, minimumStock, sellerAccountId, pageable)` en `repository/ProductRepository` con las mismas condiciones de visibilidad y `p.ownerAccountId = :sellerAccountId`. **RF-3, RF-5, RF-8.** Done when: `ProductRepositoryIntegrationTest` comprueba que solo aparecen publicaciones visibles del vendedor y que el `count` ignora a los demás vendedores.

- [x] T2. Agregar `findPublishedBySellerAndName(stage, minimumStock, sellerAccountId, name, pageable)` en `repository/ProductRepository` con `lower(p.name) like lower(concat('%', :name, '%'))`. **RF-4, RF-6, RF-15.** Done when: `ProductRepositoryIntegrationTest` comprueba seller + `name`, insensibilidad a mayúsculas, acentos significativos y orden estable.

- [x] T3. Agregar en `controller/PublicationController.list` el `@RequestParam(required = false) String sellerAccountId` y reenviarlo al servicio. **RF-1.** Done when: `PublicationControllerWebTest` verifica que el parámetro llega al servicio y que un UUID inválido no produce `400`.

- [x] T4. Extender `service/PublicationService.list` a `(name, rawPage, rawSize, rawSellerAccountId)` y normalizar ausente/vacío como "sin filtro"; actualizar las llamadas existentes de los tests. **RF-2, RF-16.** Done when: los tests de servicio y controller siguen verdes y, sin `sellerAccountId`, se usan `findPublished`/`findPublishedByName`.

- [x] T5. Implementar el parseo de UUID, la selección de las cuatro consultas y el uso de `totalItems`/`totalPages` del `Page` filtrado, conservando `PAGE_SORT`, el tope de `size` y el clamp de página. **RF-3, RF-4, RF-6, RF-7, RF-8, RF-12, RF-15.** Done when: `PublicationServiceTest` verifica seller solo, seller + `name`, totales del vendedor, clamp y orden.

- [x] T6. Implementar el UUID inválido como página vacía 0/0 sin consultar repositorios y el UUID desconocido como página vacía 0/0 desde el `Page`. **RF-9, RF-10, RF-11.** Done when: `PublicationServiceTest` verifica ambos caminos y que el inválido no interactúa con `ProductRepository` ni `ProductImageRepository`.

- [x] T7. Verificar la regresión de contrato: `items`, `page`, `size`, `totalItems`, `totalPages` y campos de cada ítem sin cambios; panel y publicación/despublicación intactos. **RF-13, RF-14, RF-17, RF-18, RF-19.** Done when: `PublicationControllerWebTest`, `ProductControllerWebTest` y `ActuatorConfigurationTest` en verde con el JSON sin campos nuevos ni faltantes.

- [x] T8. Ejecutar la verificación completa. **NFR-1, NFR-2, NFR-3, NFR-4, NFR-5.** Done when: `./mvnw verify` termina en verde con Checkstyle y cobertura mínima de 90 % de líneas.
