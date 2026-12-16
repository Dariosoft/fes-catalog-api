# UML 007 — catalog-api

Documento de la implementación planificada en `specs/007-product-categories/plan.md`
y `tasks.md` para `catalog-api` (arquitectura Layered, prefijo `/catalog` aportado por
`ApiPathConfig`). No se agregan variables de entorno ni secretos nuevos.

## Contrato resumido

- Categorías:
  - `GET /catalog/categories?ownerAccountId=<uuid>` → `200` `[{ "id": "<uuid>", "name": "..." }]` o `[]`.
  - `POST /catalog/categories?ownerAccountId=<uuid>` con `{ "name": "..." }` → `201` `{ "id": "<uuid>", "name": "..." }`, reutilizando la existente si coincide ignorando mayúsculas.
  - `PUT /catalog/categories/{id}?ownerAccountId=<uuid>` con `{ "name": "..." }` → `200` `{ "id": "<uuid>", "name": "..." }`.
  - `DELETE /catalog/categories/{id}?ownerAccountId=<uuid>` → `204`; los productos asociados pasan a `category_id = NULL`.
- Productos:
  - `POST /catalog/products` y `PUT /catalog/products/{id}` (multipart) aceptan `categoryId` y/o `categoryName`.
  - `GET /catalog/products?ownerAccountId=<uuid>`, `items` de `GET /catalog/publication` y `GET /catalog/publication/{id}` exponen `category: { "id": "<uuid>", "name": "..." } | null`.
- Errores de categoría: `404` `categoria_no_encontrada`, `409` `conflicto_de_categoria`, `400` `datos_invalidos`; `ownerAccountId` ausente o inválido en `/catalog/categories` responde `400`.

## Secuencia principal — alta/edición de producto con categoría

```mermaid
sequenceDiagram
  participant P as Vendedor / fes-panel-api
  participant PC as ProductController
  participant PS as ProductService
  participant CS as CategoryService
  participant CL as CategoryLookup
  participant CR as CategoryRepository
  participant PR as ProductRepository
  participant M as ProductResponseMapper

  P->>PC: POST/PUT /catalog/products (multipart: datos + categoryId? + categoryName?)
  PC->>PS: create(ownerAccountId, ProductRequest) / update(ownerAccountId, id, ProductRequest)
  PS->>PS: validateRequest(request)

  alt ownerAccountId == null y hay categoryId o categoryName no vacío
    PS-->>PC: InvalidProductException (sin persistir)
    PC-->>P: 409 conflicto_de_publicacion
  else ownerAccountId presente o sin categoría
    alt categoryId no vacío
      PS->>CS: resolveForProduct(ownerAccountId, rawCategoryId, rawCategoryName)
      CS->>CL: findOwnedOrNull(ownerAccountId, rawCategoryId)
      CL->>CR: findByIdAndOwnerAccountId(id, ownerAccountId)
      CR-->>CL: Optional<Category>
      CL-->>CS: Category | null
      CS-->>PS: Category | null (ignora categoryName)
    else sin categoryId y categoryName vacío tras trim
      PS->>CS: resolveForProduct(ownerAccountId, null, categoryName)
      CS-->>PS: null
    else sin categoryId y categoryName no vacío
      PS->>CS: resolveForProduct(ownerAccountId, null, categoryName)
      CS->>CS: trim y validateName(nombre)
      CS->>CR: findByOwnerAccountIdAndNameIgnoreCase(ownerAccountId, nombre)
      CR-->>CS: Optional<Category>
      alt exists
        CS-->>PS: Category existente
      else no existe
        CS->>CR: save(Category.create(ownerAccountId, nombre))
        CR-->>CS: Category creada
        CS-->>PS: Category nueva
      end
    end

    PS->>PS: Product.openNew / update + assignCategory(category)
    PS->>PR: save(product)
    PR-->>PS: Product persistido
    PS->>M: toResponse(product, images)
    M->>M: CategoryResponse.from(product.getCategory()) | null
    M-->>PS: ProductResponse con category { id, name } | null
    PS-->>PC: ProductResponse
    PC-->>P: 201/200 JSON con category
  end
```

Notas de la secuencia:

- Si `categoryId` tiene formato inválido, no existe o pertenece a otra cuenta,
  `CategoryLookup.findOwnedOrNull` devuelve `null`; el producto se guarda con
  `category: null` y no se informa error.
- `categoryId` no vacío tiene prioridad: aunque no resuelva, se ignora `categoryName`.
- `categoryName` vacío o solo espacios equivale a ausencia de categoría.
- En `PUT`, la categoría resuelta se asigna siempre (aunque sea `null`), por lo que un
  producto actualizado sin campos de categoría queda sin categoría.
- Las lecturas `GET /catalog/products`, `GET /catalog/publication` y
  `GET /catalog/publication/{id}` usan el mismo `ProductResponseMapper` y la relación
  `Product.category`, por lo que un renombrado se refleja sin tocar productos.

## Flujos de categorías (resumen)

- `POST /catalog/categories`: `CategoryController` → `CategoryService.create` →
  `trim`/validación (`no vacío`, `≤ 30`) → `CategoryRepository.findByOwnerAccountIdAndNameIgnoreCase`
  → reutiliza o `save(Category.create(...))`.
- `PUT /catalog/categories/{id}`: `CategoryService.rename` → `CategoryLookup.findOwned`
  (404 si no existe o es ajena) → búsqueda de conflicto por cuenta ignorando mayúsculas
  (409 si existe otra categoría) → `Category.rename`.
- `DELETE /catalog/categories/{id}`: `CategoryService.delete` →
  `CategoryLookup.findOwned` → `ProductRepository.clearCategory(id)` →
  `CategoryRepository.delete(category)`. La FK `ON DELETE SET NULL` respalda la
  operación en base.

## Estructura

```mermaid
classDiagram
  class CategoryController {
    +list(ownerAccountId) List~CategoryResponse~
    +create(ownerAccountId, CategoryRequest) CategoryResponse
    +rename(id, ownerAccountId, CategoryRequest) CategoryResponse
    +delete(id, ownerAccountId) void
  }

  class ProductController {
    +list(ownerAccountId, name) List~ProductResponse~
    +create(ownerAccountId, ProductRequest) ProductResponse
    +update(id, ownerAccountId, ProductRequest) ProductResponse
    +delete(id, ownerAccountId) void
  }

  class PublicationController {
    +list(name, page, size, sellerAccountId) PublicationPageResponse
    +detail(id) PublicationDetailResponse
    +publish(ownerAccountId, id) ProductResponse
    +unpublish(ownerAccountId, id) ProductResponse
    +publishCatalog(ownerAccountId, PublishCatalogRequest) PublishCatalogResponse
  }

  class CategoryService {
    +list(ownerAccountId) List~CategoryResponse~
    +create(ownerAccountId, CategoryRequest) CategoryResponse
    +rename(ownerAccountId, id, CategoryRequest) CategoryResponse
    +delete(ownerAccountId, id) void
    +resolveForProduct(ownerAccountId, rawCategoryId, rawCategoryName) Category
    -normalizeAndValidateName(rawName) String
  }

  class CategoryLookup {
    +findOwned(ownerAccountId, id) Category
    +findOwnedOrNull(ownerAccountId, rawCategoryId) Category
  }

  class ProductService {
    +create(ownerAccountId, ProductRequest) ProductResponse
    +list(ownerAccountId, name) List~ProductResponse~
    +update(ownerAccountId, id, ProductRequest) ProductResponse
    +deleteLogically(ownerAccountId, id) void
  }

  class PublicationService {
    +list(name, rawPage, rawSize, rawSellerAccountId) PublicationPageResponse
    +detail(id) PublicationDetailResponse
    +publish(ownerAccountId, id) ProductResponse
    +unpublish(ownerAccountId, id) ProductResponse
  }

  class ProductResponseMapper {
    +toResponse(Product, List~ProductImage~) ProductResponse
    +toPublication(Product, List~ProductImage~) PublicationResponse
    +toPublicationDetail(Product, List~ProductImage~) PublicationDetailResponse
    +toPublicationPage(...) PublicationPageResponse
  }

  class CategoryRepository {
    +findByOwnerAccountIdOrderByNameAsc(ownerAccountId) List~Category~
    +findByIdAndOwnerAccountId(id, ownerAccountId) Optional~Category~
    +findByOwnerAccountIdAndNameIgnoreCase(ownerAccountId, name) Optional~Category~
  }

  class ProductRepository {
    +findByOwnerAccountIdAndDeletedAtIsNull(ownerAccountId, pageable) Page~Product~
    +findPublished(...) Page~Product~
    +findPublicById(id, stage, minimumStock) Optional~Product~
    +clearCategory(categoryId) int
  }

  class ProductImageRepository {
    +findByProductIdIn(productIds) List~ProductImage~
  }

  class Category {
    +UUID id
    +UUID ownerAccountId
    +String name
    +create(ownerAccountId, name) Category
    +rename(name) void
    +belongsTo(accountId) boolean
  }

  class Product {
    +UUID id
    +UUID ownerAccountId
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +ProductStage stage
    +Instant deletedAt
    +Category category
    +assignCategory(category) void
  }

  class CategoryRequest {
    +String name
  }

  class CategoryResponse {
    +UUID id
    +String name
    +from(Category) CategoryResponse
  }

  class ProductRequest {
    +String name
    +String description
    +BigDecimal price
    +Currency currency
    +Integer stock
    +List~MultipartFile~ images
    +String categoryId
    +String categoryName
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

  class PublicationResponse {
    +UUID id
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +List~ProductImageResponse~ images
    +CategoryResponse category
  }

  class PublicationDetailResponse {
    +UUID id
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +String description
    +UUID sellerAccountId
    +List~ProductImageResponse~ images
    +CategoryResponse category
  }

  CategoryController --> CategoryService
  ProductController --> ProductService
  PublicationController --> PublicationService

  CategoryService --> CategoryRepository
  CategoryService --> ProductRepository
  CategoryService --> CategoryLookup
  CategoryLookup --> CategoryRepository
  CategoryService ..> Category
  CategoryService ..> CategoryResponse

  ProductService --> CategoryService
  ProductService --> ProductRepository
  ProductService --> ProductImageRepository
  ProductService --> ProductResponseMapper
  ProductService ..> ProductRequest
  ProductService ..> ProductResponse

  PublicationService --> ProductRepository
  PublicationService --> ProductImageRepository
  PublicationService --> ProductResponseMapper

  ProductResponseMapper ..> ProductResponse
  ProductResponseMapper ..> PublicationResponse
  ProductResponseMapper ..> PublicationDetailResponse
  ProductResponse ..> CategoryResponse
  PublicationResponse ..> CategoryResponse
  PublicationDetailResponse ..> CategoryResponse

  CategoryRepository --> Category
  ProductRepository --> Product
  Product "0..*" --> "0..1" Category : category_id ON DELETE SET NULL
  Product ..> Category : assignCategory

  CategoryController ..> CategoryRequest
  CategoryController ..> CategoryResponse
```

- Los controladores solo delegan en servicios; ningún controlador accede a
  repositorios (Layered, `/spring-boot-layered-template`).
- `ProductRepository.clearCategory` vacía la categoría de los productos al eliminar una
  categoría; la FK `ON DELETE SET NULL` es el respaldo en base.
- `CategoryResponse` es el contrato `{ id, name }` embebido en las tres respuestas de
  producto como `category` o `null`.
- `ApiPathConfig` mantiene `/catalog` como prefijo común y Actuator queda fuera de ese
  paquete; no se agregaron capas ni variables de entorno nuevas.
