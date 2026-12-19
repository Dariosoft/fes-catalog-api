# UML 008 — catalog-api

Documento de la implementación planificada en `specs/008-product-slug-public-id/plan.md`
y `tasks.md` para `catalog-api` (arquitectura Layered con el prefijo `/catalog` aportado
por `ApiPathConfig`). No se agregan tipos, capas, dependencias, variables de entorno ni
secretos nuevos; `public_id` y `slug` viven solo en `products` de la base `catalog`.

## Contrato resumido

- Detalle público:
  - `GET /catalog/publication/{ref}` con `ref` de texto: `{publicId}` (12 base62) o
    `{slug}-{publicId}`. Resuelve siempre por `public_id`, ignora el slug recibido y
    responde el `slug` actual del producto.
  - `200`:
    ```json
    {
      "id": "<uuid-interno>",
      "name": "Zapatillas Running 2026",
      "slug": "zapatillas-running-2026",
      "publicId": "7dK2mQ9xPz1A",
      "price": 1234.50,
      "currency": "ARS",
      "stock": 10,
      "description": "...",
      "sellerAccountId": "<uuid-vendedor>",
      "images": [],
      "category": null
    }
    ```
  - `404` para UUID, formato inválido, `public_id` inexistente o publicación no visible
    (borrador/despublicada, eliminada lógicamente, sin dueño o stock `0`):
    ```json
    {"error": "producto_no_encontrado", "message": "La publicación no existe"}
    ```
  - No requiere ni recibe slug de tienda y no emite redirecciones HTTP.
- Listado público:
  - `GET /catalog/publication?name=&page=&size=&sellerAccountId=` conserva paginación,
    orden, búsqueda, `hasCategories` y filtro `sellerAccountId`; cada elemento de
    `items` suma `"slug": "<slug-actual>"` y `"publicId": "<public-id>"`, conservando
    `id`, `name`, `price`, `currency`, `stock`, `images` y `category`.
- Gestión: `POST/PUT/DELETE /catalog/products`, categorías, `publish/{id}`,
  `unpublish/{id}` y `publish-catalog` mantienen rutas, UUID internos, códigos y
  respuestas; `ProductResponse` no cambia.
- Esquema (`V7__add_product_public_id_and_slug.sql`): `products.public_id VARCHAR(12)
  NOT NULL` con `products_public_id_unique_idx` y `products_public_id_format_check`;
  `products.slug VARCHAR(200) NOT NULL` con `products_slug_not_empty_check` y sin
  unicidad; backfill de todas las filas existentes.

## Secuencia principal — detalle público `GET /catalog/publication/{ref}`

```mermaid
sequenceDiagram
  participant C as Visitante / fes-client-web
  participant PC as PublicationController
  participant PS as PublicationService
  participant PRP as PublicationReferenceParser
  participant PR as ProductRepository
  participant PIR as ProductImageRepository
  participant M as ProductResponseMapper
  participant EH as GlobalExceptionHandler

  C->>PC: GET /catalog/publication/{ref}
  PC->>PS: detail(ref)
  PS->>PRP: extractPublicId(ref)

  alt ref vacío, UUID o formato inválido
    PRP-->>PS: Optional.empty()
    PS->>EH: ProductNotFoundException("La publicación no existe")
    EH-->>C: 404 { "error": "producto_no_encontrado", "message": "La publicación no existe" }
  else {publicId} o {slug}-{publicId} válido
    PRP-->>PS: Optional.of(publicId) (slug recibido ignorado)
    PS->>PR: findPublicByPublicId(publicId, PUBLISHED, 0)
    alt publicación visible: published, deleted_at null, dueño no nulo y stock null o > 0
      PR-->>PS: Optional.of(product)
      PS->>PIR: findByProductId(product.getId())
      PIR-->>PS: List<ProductImage>
      PS->>M: toPublicationDetail(product, images)
      M-->>PS: PublicationDetailResponse con product.slug actual, product.publicId y sellerAccountId
      PS-->>PC: PublicationDetailResponse
      PC-->>C: 200 JSON con slug actual y publicId
    else inexistente o no visible
      PR-->>PS: Optional.empty()
      PS->>EH: ProductNotFoundException("La publicación no existe")
      EH-->>C: 404 { "error": "producto_no_encontrado", "message": "La publicación no existe" }
    end
  end
```

Notas de la secuencia:

- `PublicationController` solo recibe `ref` como `String` y delega; no valida reglas ni
  accede a repositorios. La ruta sigue siendo `/publication/{ref}` y `ApiPathConfig`
  mantiene el prefijo `/catalog`.
- El parser descarta explícitamente el formato UUID antes de separar por guiones; toma
  el segmento posterior al último `-` y exige slug no vacío cuando hay guion, y valida
  `^[0-9A-Za-z]{12}$`. Cualquier fallo termina en el `404` de publicación inexistente.
- `detail(ref)` conserva `@Transactional(readOnly = true)`: no regenera `slug`, no toca
  `public_id` y no modifica productos, categorías ni reservas.
- El slug que llega en `{slug}-{publicId}` no se usa para localizar el producto; el
  mapper responde el `slug` vigente del `Product`, por lo que un enlace viejo tras un
  renombrado sigue resolviendo y devuelve el slug actual.

## Flujos complementarios (resumen)

- Alta de gestión (`POST /catalog/products`): `ProductController` →
  `ProductService.create` → validaciones y `CategoryService.resolveForProduct` como hoy
  → `ProductIdentityFactory.openNew(ownerAccountId, details, category)` →
  `ProductPublicIdGenerator.next()` con `ProductRepository.existsByPublicId` y reintento
  hasta 10 candidatos → `ProductSlugGenerator.fromName(name)` →
  `Product.openNew(owner, details, publicId, slug)` → `ProductRepository.save(product)`
  → imágenes como hoy. Ante violación del índice único `products_public_id_unique_idx`
  por carrera concurrente se genera un `public_id` nuevo y se reintenta el registro; los
  demás errores se propagan.
- `publish-catalog`: `PublicationService.publishOwnerlessProducts` crea cada producto
  sin dueño con `ProductIdentityFactory.openNew(null, details, null)` y luego aplica
  `takeOwnership`, `publish` y `save`.
- Edición y renombrado (`PUT /catalog/products/{id}`): `ProductService.update` calcula
  `ProductSlugGenerator.fromName(request.name())` y llama `product.update(details, slug)`;
  el `Product` solo reemplaza `slug` si `name` cambió, y `publicId` no tiene mutador.
- Backfill: `V7__add_product_public_id_and_slug.sql` agrega columnas nullable, rellena
  todas las filas con `public_id` base62 único y `slug` derivado con la misma regla
  (`producto` como fallback) conservando el resto de columnas y relaciones, y después
  aplica `NOT NULL`, checks e índice único.
- Listado público (`GET /catalog/publication`): `PublicationService.list` mantiene
  `@Transactional(readOnly = true)`, filtro `sellerAccountId`, búsqueda, orden y
  paginación; `PublicationResponseMapper`/`ProductResponseMapper` agrega `slug` y
  `publicId` a cada `PublicationResponse`.

## Estructura

```mermaid
classDiagram
  class PublicationController {
    +list(name, page, size, sellerAccountId) PublicationPageResponse
    +detail(ref: String) PublicationDetailResponse
    +publishCatalog(ownerAccountId, PublishCatalogRequest) PublishCatalogResponse
    +publish(ownerAccountId, id: UUID) ProductResponse
    +unpublish(ownerAccountId, id: UUID) ProductResponse
  }

  class ProductController {
    +list(ownerAccountId, name, page, size) ProductPageResponse
    +create(ownerAccountId, request) ProductResponse
    +update(ownerAccountId, id, request) ProductResponse
    +delete(ownerAccountId, id) void
  }

  class ProductService {
    -ProductIdentityFactory identityFactory
    -ProductSlugGenerator slugGenerator
    -ProductRepository productRepository
    -ProductImageRepository productImageRepository
    -ProductResponseMapper responseMapper
    +create(ownerAccountId, ProductRequest) ProductResponse
    +update(ownerAccountId, id, ProductRequest) ProductResponse
    +list(ownerAccountId, name, page, size) ProductPageResponse
    +deleteLogically(ownerAccountId, id) void
  }

  class PublicationService {
    -ProductRepository productRepository
    -ProductImageRepository productImageRepository
    -ProductResponseMapper responseMapper
    -PublicationReferenceParser referenceParser
    -ProductIdentityFactory identityFactory
    +list(name, rawPage, rawSize, rawSellerAccountId) PublicationPageResponse
    +detail(ref: String) PublicationDetailResponse
    +publishCatalog(ownerAccountId, PublishCatalogRequest) PublishCatalogResponse
    +publish(ownerAccountId, id) ProductResponse
    +unpublish(ownerAccountId, id) ProductResponse
  }

  class ProductIdentityFactory {
    -ProductPublicIdGenerator publicIdGenerator
    -ProductSlugGenerator slugGenerator
    +openNew(ownerAccountId, ProductDetails, Category) Product
  }

  class ProductPublicIdGenerator {
    -String ALPHABET
    -int LENGTH = 12
    -int MAX_ATTEMPTS = 10
    -SecureRandom random
    +next() String
  }

  class ProductSlugGenerator {
    +fromName(name) String
  }

  class PublicationReferenceParser {
    +extractPublicId(ref) Optional~String~
  }

  class ProductRepository {
    +existsByPublicId(publicId) boolean
    +findPublicByPublicId(publicId, stage, minimumStock) Optional~Product~
    +findPublished(stage, minimumStock, pageable) Page~Product~
    +findPublishedBySeller(stage, minimumStock, sellerAccountId, pageable) Page~Product~
    +findByOwnerAccountIdAndDeletedAtIsNull(ownerAccountId, pageable) Page~Product~
  }

  class ProductImageRepository {
    +findByProductId(productId) List~ProductImage~
  }

  class ProductResponseMapper {
    +toResponse(Product, List~ProductImage~) ProductResponse
    +toPublication(Product, List~ProductImage~) PublicationResponse
    +toPublicationDetail(Product, List~ProductImage~) PublicationDetailResponse
    +toPublicationPage(...) PublicationPageResponse
  }

  class Product {
    +UUID id
    +String publicId
    +String slug
    +UUID ownerAccountId
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +ProductStage stage
    +Instant deletedAt
    +Category category
    +openNew(ownerAccountId, ProductDetails, publicId, slug)$ Product
    +update(ProductDetails, slug) void
    +publish() void
    +unpublish() void
    +takeOwnership(accountId) void
    +deleteLogically(now) void
    +assignCategory(category) void
  }

  class PublicationResponse {
    +UUID id
    +String name
    +String slug
    +String publicId
    +BigDecimal price
    +Currency currency
    +Integer stock
    +List~ProductImageResponse~ images
    +CategoryResponse category
  }

  class PublicationDetailResponse {
    +UUID id
    +String name
    +String slug
    +String publicId
    +BigDecimal price
    +Currency currency
    +Integer stock
    +String description
    +UUID sellerAccountId
    +List~ProductImageResponse~ images
    +CategoryResponse category
  }

  class ProductResponse {
    +UUID id
    +UUID ownerAccountId
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +ProductStage stage
    +List~ProductImageResponse~ images
    +CategoryResponse category
  }

  class ProductImage {
    +UUID id
    +UUID productId
    +String objectKey
    +String contentType
  }

  class Category {
    +UUID id
    +UUID ownerAccountId
    +String name
  }

  PublicationController --> PublicationService
  ProductController --> ProductService

  PublicationService --> PublicationReferenceParser
  PublicationService --> ProductIdentityFactory
  PublicationService --> ProductRepository
  PublicationService --> ProductImageRepository
  PublicationService --> ProductResponseMapper

  ProductService --> ProductIdentityFactory
  ProductService --> ProductSlugGenerator
  ProductService --> ProductRepository
  ProductService --> ProductImageRepository
  ProductService --> ProductResponseMapper

  ProductIdentityFactory --> ProductPublicIdGenerator
  ProductIdentityFactory --> ProductSlugGenerator
  ProductIdentityFactory ..> Product : crea con identidad
  ProductPublicIdGenerator --> ProductRepository : existsByPublicId

  ProductRepository --> Product
  ProductImageRepository --> ProductImage
  Product "0..*" --> "0..1" Category : category_id

  ProductResponseMapper ..> PublicationResponse
  ProductResponseMapper ..> PublicationDetailResponse
  ProductResponseMapper ..> ProductResponse

  note for Product "products.public_id VARCHAR(12) NOT NULL\nproducts_public_id_unique_idx\nproducts.slug VARCHAR(200) NOT NULL\nCHECK public_id ~ '^[0-9A-Za-z]{12}$'\nCHECK slug <> ''"
```

- Los controladores solo delegan en servicios; ningún controlador accede a
  repositorios (Layered, `/spring-boot-layered-template`).
- `ProductService` usa `ProductIdentityFactory` para el alta y `ProductSlugGenerator`
  para decidir el slug de la edición; no genera `publicId` directamente ni muta la
  identidad en actualizaciones.
- `PublicationService` resuelve el detalle a través de `PublicationReferenceParser` y
  `ProductRepository.findPublicByPublicId`, y crea productos sin dueño a través de
  `ProductIdentityFactory`; el mapper es el único punto que expone `slug` y `publicId`
  en `PublicationResponse` y `PublicationDetailResponse`.
- `ProductResponse` de gestión conserva su contrato; `PublicationDetailResponse` conserva
  `sellerAccountId` y ambos DTOs públicos conservan imágenes y categoría.
- `ApiPathConfig` mantiene `/catalog` como prefijo común; Actuator, configuración,
  `application.yaml`, CORS, storage y RabbitMQ no cambian.
