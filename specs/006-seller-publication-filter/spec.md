# Spec 006 — Filtro de publicaciones por vendedor

## Contexto y objetivo

La spec 002 dejó una grilla pública paginada de publicaciones con filtro opcional por
nombre, y la spec 003 agregó el detalle de una publicación. El Storefront ahora necesita
que el visitante pueda acotar el catálogo a las publicaciones de un vendedor concreto.
Este corte extiende la consulta pública paginada `GET /catalog/publication` para aceptar
un filtro opcional por vendedor mediante el parámetro `sellerAccountId` de tipo UUID,
combinable con `name`, `page` y `size`. La visibilidad, los totales y la paginación se
calculan solo sobre las publicaciones de ese vendedor y, combinado con el filtro por
nombre, se aplican ambos a la vez. Sin el filtro, el comportamiento actual no cambia. Un
vendedor inexistente, sin publicaciones o con un identificador vacío o inválido se
comporta como un vendedor sin publicaciones, no como un error. La página, el título, el
checkbox y la navegación del filtro viven en el Storefront; este corte solo expone y
resuelve el filtro en la lectura pública, sin agregar datos de tienda ni acceder a otras
bases.

## Usuarios / actores

- **Visitante de la tienda**: persona sin sesión que acota la grilla pública a un
  vendedor concreto y combina ese filtro con la búsqueda por nombre.
- **Storefront (`fes-client-web`)**: aplicación de navegador que ofrece el control de
  filtro por vendedor y consume la lectura pública filtrada, conservando la búsqueda,
  la página y el tamaño.
- **Vendedor**: dueño de las publicaciones que se filtran; no opera nada en este corte.
- **Operación/Infra**: mantiene las rutas, health checks y métricas; no gestiona el
  contenido del catálogo.

## Historias de usuario

- H1: Como visitante quiero filtrar la grilla por un vendedor para ver solo sus
  publicaciones y no las de todos los vendedores.
- H2: Como visitante quiero combinar el filtro por vendedor con la búsqueda por nombre
  para acotar mejor lo que busco.
- H3: Como visitante quiero que los totales y la paginación reflejen solo al vendedor
  que filtré para recorrer resultados coherentes.
- H4: Como visitante quiero que un vendedor sin publicaciones disponibles muestre una
  grilla vacía en lugar de un error para poder seguir navegando.
- H5: Como visitante quiero que, si no filtro por vendedor, la grilla siga mostrando
  las publicaciones de todos los vendedores como hasta ahora.
- H6: Como visitante quiero que un filtro por vendedor con un identificador vacío o
  inválido muestre una grilla vacía en lugar de un error para poder seguir navegando.

## Requisitos funcionales (criterios de aceptación en EARS)

- RF-1: EL SISTEMA aceptará en `GET /catalog/publication` el parámetro opcional
  `sellerAccountId`, de tipo UUID, junto a los parámetros existentes `name`, `page` y
  `size`.
- RF-2: CUANDO se consulte `GET /catalog/publication` sin `sellerAccountId`, EL SISTEMA
  devolverá las publicaciones de todos los vendedores como hasta ahora.
- RF-3: CUANDO se consulte `GET /catalog/publication` con `sellerAccountId`, EL SISTEMA
  devolverá únicamente las publicaciones de ese vendedor.
- RF-4: DONDE se combine `sellerAccountId` con el filtro `name`, EL SISTEMA devolverá
  únicamente las publicaciones que cumplan ambos filtros a la vez.
- RF-5: EL SISTEMA aplicará el filtro por vendedor sobre las mismas condiciones de
  visibilidad que ya usa la lectura pública actual.
- RF-6: CUANDO se aplique `sellerAccountId`, EL SISTEMA calculará `totalItems` como la
  cantidad total de publicaciones de ese vendedor que cumplan las condiciones de
  visibilidad y el filtro `name`, independientemente de la página solicitada.
- RF-7: CUANDO se aplique `sellerAccountId`, EL SISTEMA calculará `totalPages` como la
  cantidad de páginas necesarias para recorrer `totalItems` con el `size` aplicado.
- RF-8: CUANDO se aplique `sellerAccountId`, EL SISTEMA paginará únicamente sobre las
  publicaciones de ese vendedor.
- RF-9: SI `sellerAccountId` identifica a un vendedor inexistente, ENTONCES EL SISTEMA
  devolverá una página vacía con `totalItems` igual a 0 y `totalPages` igual a 0, sin
  tratarlo como error.
- RF-10: SI `sellerAccountId` identifica a un vendedor que existe pero no tiene
  publicaciones que cumplan las condiciones de visibilidad y el filtro `name`, ENTONCES
  EL SISTEMA devolverá una página vacía con `totalItems` igual a 0 y `totalPages` igual
  a 0, sin tratarlo como error.
- RF-11: SI `sellerAccountId` llega vacío o con un formato inválido, ENTONCES EL SISTEMA
  lo tratará como un vendedor sin publicaciones y devolverá una página vacía con
  `totalItems` igual a 0 y `totalPages` igual a 0, sin tratarlo como error.
- RF-12: SI con `sellerAccountId` la página solicitada supera `totalPages` y el vendedor
  tiene publicaciones que cumplen las condiciones, ENTONCES EL SISTEMA devolverá la
  última página disponible de ese vendedor con los `totalItems` y `totalPages` reales.
- RF-13: EL SISTEMA mantendrá sin cambios la forma de la respuesta paginada de
  `GET /catalog/publication`, con los campos `items`, `page`, `size`, `totalItems` y
  `totalPages`.
- RF-14: EL SISTEMA mantendrá sin cambios los campos de cada elemento de `items` de la
  lectura pública.
- RF-15: EL SISTEMA conservará sin cambios el orden de los resultados de la lectura
  pública cuando se aplique `sellerAccountId`.
- RF-16: EL SISTEMA conservará sin cambios el filtro `name` y la paginación cuando no se
  indique `sellerAccountId`.
- RF-17: EL SISTEMA conservará sin cambios el contrato del panel y las operaciones de
  publicación y despublicación de productos.
- RF-18: EL SISTEMA conservará los endpoints de Actuator, health checks y métricas
  usados por Kubernetes.
- RF-19: EL SISTEMA no modificará el estado de ninguna publicación a causa de la
  consulta filtrada.

## Requisitos no funcionales

- NFR-1: La lectura pública filtrada no requerirá sesión, token ni credenciales de
  almacenamiento.
- NFR-2: EL SISTEMA resolverá el filtro por vendedor únicamente con datos de la base
  `catalog` y no leerá ni escribirá tablas de otros dominios ni datos de tienda.
- NFR-3: Los mensajes visibles al usuario estarán en español y el contrato, los nombres
  y la documentación técnica en inglés.
- NFR-4: EL SISTEMA conservará las rutas, health checks y métricas que usa Kubernetes.
- NFR-5: La consulta filtrada será de solo lectura y no alterará la disponibilidad ni el
  comportamiento de la lectura sin filtro ni del panel.

## Casos límite

- Vendedor inexistente: página vacía con `totalItems` y `totalPages` en cero, sin error.
- Vendedor sin publicaciones: página vacía con totales en cero, sin error.
- Catálogo sin publicaciones en absoluto y filtro por vendedor: página vacía con totales
  en cero, sin error.
- Vendedor con publicaciones pero ninguna visible (en borrador, despublicada, borrada
  lógicamente o con stock igual a cero): página vacía con totales en cero.
- Vendedor con publicaciones visibles pero ninguna que coincida con el filtro `name`:
  página vacía con totales en cero.
- `sellerAccountId` vacío o con formato inválido: se trata como vendedor sin
  publicaciones, con página vacía y totales en cero, sin error.
- Combinación de `sellerAccountId` y `name` con coincidencias: solo se devuelven las
  publicaciones que cumplen ambos filtros.
- Filtro `name` sin `sellerAccountId`: idéntico al comportamiento actual.
- Sin `sellerAccountId`: idéntico al comportamiento actual.
- Página solicitada más allá de la última disponible del vendedor: se ajusta a la última
  página disponible de ese vendedor con los totales reales.
- `size` mayor a 100 con filtro por vendedor: se limita a 100, igual que hoy.
- Vendedor con una sola publicación visible: `totalPages` igual a 1.
- Vendedor con publicaciones visibles y otras publicaciones de otros vendedores en el
  catálogo: los demás vendedores no aparecen en el resultado filtrado.
- Cambios de visibilidad de publicaciones del vendedor entre dos páginas consecutivas:
  el recorrido puede repetir u omitir alguna publicación y no es un error.

## Fuera de alcance

- La página, el título, el checkbox, el control y la navegación del filtro por vendedor
  en el Storefront (`fes-client-web`).
- Los datos de tienda del vendedor y el acceso al servicio o la base que los posee
  (`account-api`).
- La creación, edición o gestión de la tienda del vendedor.
- Los filtros por precio, categoría u otros distintos de vendedor y nombre.
- La agrupación de resultados por vendedor, las facetas y los recuentos por vendedor.
- La ordenación elegida por el visitante.
- El rediseño de la lectura sin filtro, del filtro por nombre y de la paginación
  existentes.
- El contrato del panel, el alta, la edición, la publicación, la despublicación y el
  borrado de productos.
- La vista de detalle de una publicación.
- La autenticación, el login y la validación de sesión.
- La publicación de eventos de catálogo por RabbitMQ.
- El almacenamiento en caché, CDN o agregados de catálogo.
- La definición del esquema físico, las migraciones, las tablas, las clases, los
  paquetes y todo detalle técnico (pertenece al plan).

## Criterios de finalización

- Todos los RF con test automatizado en verde, incluidos el filtrado por vendedor, la
  combinación con el filtro `name`, los totales, la paginación y las respuestas de
  página vacía.
- `./mvnw verify` en verde, incluido Checkstyle.
- Demo manual: consultar la lectura pública con y sin `sellerAccountId`, combinar el
  filtro con `name`, recorrer al menos dos páginas de un vendedor y verificar que solo
  aparecen sus publicaciones y que los totales reflejan solo a ese vendedor.
- Demo manual de vendedor vacío: un vendedor inexistente, uno sin publicaciones y uno
  con `sellerAccountId` vacío o inválido devuelven página vacía con totales en cero, sin
  error.
- La lectura sin filtro, el contrato del panel y los endpoints de Actuator responden
  igual que antes del cambio.

## Dudas abiertas

- Ninguna.
