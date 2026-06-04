# Approaches DI para Arquitectura api / impl / integration

Análisis de compatibilidad de cada approach DI con una arquitectura multi-módulo Gradle
donde las features se organizan en módulos `api`, `impl` e `integration`.

**Ejemplo realista implementado** en este proyecto (post-refactor):
- `observability-api/` — SdkLogger (interface)
- `feature-observability-impl/` — AndroidSdkLogger + ObservabilityProvider (Dagger/Pure/KI) + ObservabilityKoinProvider + ObservabilitySweetSpiProvider
- `feature-*-api/` — interfaces públicas per-feature (módulos top-level)
- `sdk/api/` — Umbrella: **SdkConfig** + StorageBackend + re-exports feature-apis
- `di-contracts/` — **Neutro**: FeatureContribution + FeatureProvider (con Flavor) + SyntheticFeatureProvider + Resolver + ServiceRegistry/AutoServiceRegistry. NO importa nada de `sdk:api` ni de `feature-*-api`
- `feature-*-impl/` — Dagger Components + Default*Service + **Bundles internos** (p.ej. EncBundle) + factory functions publicas (`buildEncBundle`, `buildAuthService`, ...) + Providers con flavor (DAGGER/PURE/KI) + KoinProvider + SweetSpiProvider
- 18 variantes de wiring (ver lista abajo)
- `sample-multimodule/` — app consumidora que solo depende de `sdk/wiring-h` (Pattern H)

**Cambios estructurales respecto a la documentacion antigua**:
- `Provisions` (global hierarchy en di-contracts) **eliminado**. Cada feature define su
  Bundle local si expone multi-servicio.
- `feature-core-api` **eliminado**. SdkConfig se movio a `sdk/api`.
- `PureFeatureProvider` y `KIFeatureProvider` **eliminados** — unificados bajo
  `FeatureProvider` con tag `Flavor`.
- `CoreComponent` Dagger **eliminado** — trivialidad (SdkConfig se registra via
  SyntheticFeatureProvider que el wiring inyecta en init).

Para implementaciones Dagger, ver [patterns-overview.md](../multimodule/patterns-overview.md).
Para conceptos DI, ver [consumer-isolation.md](../shared/consumer-isolation.md).
Para dependencias cruzadas, ver [cross-feature-deps.md](../shared/cross-feature-deps.md).
Para el approach hybrid, ver [patterns-overview.md](../monolithic/patterns-overview.md).

---

## La Arquitectura

```
observability-api/              → SdkLogger (interface)
feature-observability-impl/     → AndroidSdkLogger + Observability{,Pure,KI,Koin,SweetSpi}Provider
                                    (persistent = true; discovered via ServiceLoader/sweet-spi)

feature-enc-api/             → EncryptionApi, HashApi
feature-auth-api/            → AuthApi, AuthToken
feature-stor-api/            → StorageApi
feature-ana-api/             → AnalyticsApi
feature-syn-api/             → SyncApi, SyncResult

feature-core-impl/           → Core{,Pure,KI}Provider (registra SdkConfig como servicio)
feature-enc-impl/            → EncComponent (implements EncBundle) + DefaultEncryptionService/Hash
                                + fun buildEncBundle(logger) [publica]
                                + Enc{,Pure,KI,Koin,SweetSpi}Provider
                                + EncFeatureId [marker neutra para E/E2]
feature-auth-impl/           → AuthComponent + DefaultAuthService
                                + fun buildAuthService(enc, logger) [publica]
                                + Auth{,Pure,KI,Koin,SweetSpi}Provider + AuthFeatureId
feature-stor-impl/           → StorComponent + DefaultSecureStorageService
                                + fun buildStorageService(ctx, cfg, enc, hash, logger) [publica]
                                + Stor{,Pure,KI,Koin,SweetSpi}Provider + StorFeatureId
feature-ana-impl/            → AnaComponent + DefaultAnalyticsService
                                + fun buildAnalyticsService(logger) [publica]
                                + Ana{,Pure,KI,Koin,SweetSpi}Provider + AnaFeatureId
feature-syn-impl/            → SynComponent + DefaultSyncService
                                + fun buildSyncService(auth, stor, enc, logger) [publica]
                                + Syn{,Pure,KI,Koin,SweetSpi}Provider + SynFeatureId

sdk/
  api/                       → SdkConfig + StorageBackend + MultiModuleSdkApi + re-exports feature-apis
  (di-contracts vive en raiz, no en sdk/)

di-contracts/                → NEUTRO: FeatureContribution + FeatureProvider (Flavor) +
                                SyntheticFeatureProvider + Resolver + ServiceRegistry/AutoServiceRegistry
                                + Scopes + SdkScope + LazyCreationTracker. CERO imports de
                                `com.grinwich.sdk.api.*` ni feature-apis.
di-contracts-koin/           → KoinFeatureProvider (implements FeatureContribution) + CreationTracker.

sdk/
  sdk-wiring/                → Pattern D: direct lazy ensure*()
  wiring-e/                  → Pattern E: ServiceRegistry + topo-sort
  wiring-e2/                 → Pattern E2: AutoServiceRegistry + DFS lazy
  wiring-g/                  → Pattern G: Factory Functions (Components internal)
  wiring-h/                  → Pattern H: Auto-Discovery FeatureProviders (Flavor.DAGGER, DFS resolver)
  wiring-h2/                 → Pattern H2: H lazy-factory sibling — Resolver en modo lazyServices (factory por servicio, singleton via @Scope de Dagger)
  wiring-i/                  → Pattern I: FeatureProviders Flavor.PURE (direct constructor injection, zero DI framework)
  wiring-j/                  → Pattern J: FeatureProviders Flavor.KI (kotlin-inject Components, KSP)
  wiring-k/                  → Pattern K: AndroidManifest metadata discovery (Firebase-style, same FeatureProviders as H)
  wiring-l/                  → Pattern L: Koin + ServiceLoader (Partial KMP)
  wiring-m/                  → Pattern M: Koin Manual Wiring (Partial KMP)
  wiring-n/                  → Pattern N: sweet-spi + Koin (Full KMP)
  wiring-o/                  → Pattern O: Koin DSL Modules (Full KMP)
  wiring-o2/                 → Pattern O2: Koin DSL + Auto-Discovery (Full KMP)
  wiring-p/                  → Pattern P: Koin Annotations (Full KMP)
  wiring-p2/                 → Pattern P2: Koin Annotations + Auto-Discovery (Full KMP)
  wiring-q/                  → Pattern Q: Hilt-style Dagger (Android-only)
  wiring-q2/                 → Pattern Q2: Hilt-style Dagger Simplified (Android-only)

sample-multimodule/          → App consumidora que solo depende de sdk/wiring-h (Pattern H)
```

### Reglas de visibilidad Gradle (post-refactor)

```
feature-auth-impl  →  depends on  →  di-contracts (FeatureProvider, Flavor, Resolver) + AuthScope
                                     feature-auth-api (AuthApi, AuthToken)
                                     feature-enc-api (EncryptionApi — cross-feature)
                                     observability-api (SdkLogger)
                   →  NUNCA depende de →  feature-enc-impl, feature-core-impl, sdk:api

app                →  depends on  →  sdk-wiring-X (implementation)
                                     feature-x-api (solo interfaces, via api() en sdk/api)
                   →  NUNCA depende de →  feature-x-impl directamente

sdk-wiring-X       →  Requisito 12 (abstraccion runtime-flexible):
                   → H/I/J/K/L/M/N: runtimeOnly(feature-*-impl) — apto para BYOF
                   → E/E2/G/sdk-wiring/O/O2/P/P2/Q/Q2: implementation(feature-*-impl) —
                     acoplamiento compile-time

di-contracts       →  depends on  →  SOLO javax.inject (para @Scope annotations)
                   →  NUNCA importa tipos de sdk/api ni de feature-*-api — 100% neutro
```

### Requisitos derivados

| # | Requisito | Por qué |
|---|-----------|---------|
| R1 | **Compilación aislada por feature** | Cada `:impl` compila solo. No necesita otros `:impl` |
| R2 | **App no importa impl** | La app solo ve interfaces de `:api` |
| R3 | **Features solo ven apis** | `feature-auth:impl` depende de `feature-encryption:api`, no `:impl` |
| R4 | **Cross-feature automáticas** | Auth inyecta EncryptionApi sin wiring manual |
| R5 | **Lean binary** | Features no incluidas no están en el APK |
| R6 | **Escalabilidad** | Añadir la feature 51 no requiere editar archivos centrales |
| R7 | **Compile-time safety** | Dependencias faltantes detectadas en compilación |
| R8 | **Módulo wiring centralizado** | Un solo punto que ensambla todo |

---

## Evaluación por Approach

### Dagger A — Monolítico

**Compatibilidad: BAJA**

```
sdk-wiring/
  @Component(modules = [CoreModule, EncModule, AuthModule, StorModule, SynModule, ...])
  interface SdkComponent { ... }
```

El `@Component` único vive en `sdk-wiring` y lista TODOS los `@Module` de todos los `:impl`.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ⚠️ | Cada `:impl` compila solo, pero `sdk-wiring` recompila todo el grafo |
| R2 App no importa impl | ✅ | App ve solo `sdk-wiring` facade |
| R3 Features solo ven apis | ✅ | Los `@Module` reciben interfaces por constructor |
| R4 Cross-feature | ✅ | Automático — mismo grafo |
| R5 Lean binary | ❌ | **TODAS las features compiladas en el binario** |
| R6 Escalabilidad | ❌ | Cada feature nueva = editar anotación `@Component` |
| R7 Compile-time safety | ✅ | Dagger valida en compilación |
| R8 Módulo wiring | ✅ | `sdk-wiring` |

**Pro:** Cross-deps triviales. Un grafo, todo resuelve automáticamente.
**Contra:** No hay inicialización selectiva real. El binario incluye todo. El `@Component` crece con cada feature. Funciona como "monocomponente en módulo separado" — la separación Gradle no aporta lean binary.

**Indicado para:** SDKs pequeños (< 10 features) donde el tamaño de binario no importa y quieres máxima simplicidad con compile-time safety.

---

### Dagger B — Per-Feature Components

**Compatibilidad: MEDIA (con limitaciones serias a escala)**

```
feature-auth:impl/
  @Component(modules = [AuthModule::class])
  internal interface AuthComponent {
    fun auth(): AuthApi
    @Component.Builder interface Builder {
      @BindsInstance fun core(core: AuthCoreApis): Builder  // ← God Object
      fun build(): AuthComponent
    }
  }

sdk-wiring/
  // Conecta manualmente, necesita crear AuthCoreApisImpl
  fun getOrInitAuth(): AuthComponent {
    val enc = getOrInitEncryption()
    return DaggerAuthComponent.builder()
      .core(AuthCoreApisImpl(coreConfig, coreLogger, enc.encryption()))
      .build()
  }
```

Cada feature tiene su Component en su `:impl`. El problema: cómo pasa cross-deps.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada Component compila en su `:impl` |
| R2 App no importa impl | ✅ | App ve solo facade |
| R3 Features solo ven apis | ✅ | `AuthCoreApis` recibe `EncryptionApi` (interfaz de `:api`) |
| R4 Cross-feature | ⚠️ | **Manual** — CoreApis extendido por cada cross-dep |
| R5 Lean binary | ✅ | Solo se compilan los `:impl` incluidos |
| R6 Escalabilidad | ❌ | **God Object — cada cross-dep añade un campo a CoreApis** |
| R7 Compile-time safety | ✅ | Dagger valida cada Component en compilación |
| R8 Módulo wiring | ✅ | `sdk-wiring` construye y conecta Components |

**El problema del God Object en multi-módulo:**

```kotlin
// feature-auth:impl — necesita EncryptionApi
interface AuthCoreApis : CoreApis {
    val encryptionService: EncryptionApi
}

// feature-sync:impl — necesita Auth + Storage + Encryption
interface SyncCoreApis : CoreApis {
    val authService: AuthApi
    val storageService: StorageApi
    val encryptionService: EncryptionApi
}
```

Con 15 features interconectadas, `SyncCoreApis` conoce TODOS los servicios del SDK.
El `sdk-wiring` debe crear N implementaciones `XxxCoreApisImpl` manualmente.
A escala, el módulo wiring se convierte en un mapeo exhaustivo de todo el grafo.

**Pro:** Verdadero lean binary. Cada `:impl` compila independientemente. Compile-time safety.
**Contra:** CoreApis escala linealmente con cross-deps. A 50+ features con dependencias cruzadas, el wiring manual es insostenible.

**Indicado para:** SDKs con features **verdaderamente independientes** (pocas cross-deps). Ej: SDK de analytics + crash reporting + logging donde cada feature vive aislada.

---

### Dagger C — ServiceLoader

**Compatibilidad: MEDIA (solo JVM)**

```
feature-auth:impl/
  class AuthInit : FeatureInitializer {
    override val id = "auth"
    override val dependencies = setOf("encryption")
    override fun init(resolver: ServiceResolver) {
      val enc = resolver.get<EncryptionApi>()
      // build component...
    }
  }

  // META-INF/services/com.example.FeatureInitializer
  // com.example.auth.impl.AuthInit

sdk-wiring/
  ServiceLoader.load(FeatureInitializer::class.java)
    .forEach { it.init(resolver) }
```

Cada `:impl` declara su FeatureInitializer y lo registra en META-INF/services.
`sdk-wiring` descubre automáticamente.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` compila solo |
| R2 App no importa impl | ✅ | ServiceLoader descubre |
| R3 Features solo ven apis | ✅ | `resolver.get<T>()` devuelve interfaz |
| R4 Cross-feature | ⚠️ | **Manual vía resolver** — similar a B pero con runtime lookup |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos en classpath |
| R6 Escalabilidad | ⚠️ | Auto-discovery elimina edición central, pero cross-deps son manuales |
| R7 Compile-time safety | ⚠️ | Dagger valida cada Component, pero **ServiceLoader no valida el grafo completo** |
| R8 Módulo wiring | ✅ | `sdk-wiring` (o automático vía ServiceLoader) |

**Pro:** Auto-discovery genuino — añadir dependencia Gradle = feature registrada. Zero cambios en `sdk-wiring`.
**Contra:** Solo JVM (no KMP). Errores silenciosos si META-INF tiene typo. Cross-deps manuales vía resolver (mismo problema que B). No es compile-time safe a nivel de grafo completo.

**Indicado para:** SDKs JVM-only donde las features son mayoritariamente independientes y el auto-discovery es crítico (muchas features, muchos consumidores con distintas combinaciones).

---

### Dagger D — Component Dependencies

**Compatibilidad: ALTA (el modelo natural para esta arquitectura)**

> **Nota sobre el código real (baseline) vs. la técnica conceptual.**
> El baseline del demo etiquetado **Pattern D** es `com.grinwich.sdk.wiring.MultiModuleSdk`
> (módulo `sdk/sdk-wiring/`, ver [SdkTestConfig.kt](../../benchmark/src/androidTest/kotlin/com/grinwich/benchmark/SdkTestConfig.kt)
> mapea `"D" -> MultiModuleSdk`). Ese baseline implementa la idea de forma **pragmática**, NO con
> `@Component(dependencies=[…])`:
> - **Factory functions** públicas por feature (`buildEncBundle`, `buildAuthService`,
>   `buildStorageService`, `buildAnalyticsService`, `buildSyncService`, `buildLogger`) en vez de
>   importar `DaggerXxxComponent`.
> - **Campos nullable hardcodeados** (`_enc`, `_auth`, `_storage`, `_analytics`, `_sync`) materializados
>   bajo `synchronized(lock)`, más un `_logger` **separado** que persiste a través de `shutdown()/init()`.
> - Un **dispatcher `when (clazz)`** dentro de `get(clazz)` que mapea cada `*Api` a su `ensure*()`.
> - `builtFeatureCount` cuenta `_enc + _auth + _storage + _analytics + _sync` (máx 5); el logger
>   **nunca** se cuenta (es infraestructura, vive en su campo aparte).
>
> Todo lo que sigue (`@Component(dependencies=[CoreProvisions::class])`, las interfaces
> `CoreProvisions`/`EncProvisions`/`AuthProvisions`/`ObservabilityProvisions`, `CoreComponent`,
> `feature-core-api`) es la **técnica conceptual** que D ilustra — la forma canónica de Dagger
> multi-módulo. Esos nombres `*Provisions` son **contratos ilustrativos**, NO tipos presentes en el
> código actual (el refactor los eliminó: las features hoy exponen factories + `*FeatureId` markers,
> ver los comentarios en `CoreFeatureId.kt`/`EncBundle.kt`). El `when` dispatcher del baseline es la
> versión concreta del mismo eje de wiring central que la técnica describe abajo.

**Requisito previo (técnica conceptual):** Módulo `sdk/di-contracts/` que contendría todas las
**provision interfaces** (plain Kotlin, SIN `@Component`), **scopes** per-feature y `RegistryInfra`.
Sería un módulo único — no se divide en contratos per-feature.
Cada feature-impl dependería de `di-contracts` para obtener las provision interfaces que necesita.
(En el código real `sdk/di-contracts/` sí existe, pero contiene `RegistryInfra`/`ServiceKey`/
`ProviderAllowlist` para los patrones de discovery, no las interfaces `*Provisions`.)

Dagger 2 no requiere que `dependencies=[...]` sea un `@Component` — acepta
**cualquier interfaz** con provision methods. Esto es lo que permite la separación limpia.

**Esquema ilustrativo de la técnica** (nombres `*Provisions`/`CoreComponent` conceptuales, no en el
código actual — ver nota arriba):

```
sdk/di-contracts/                  ← contrato CoreProvisions (plain Kotlin, depends on core-api)
  interface CoreProvisions {
    fun config(): SdkConfig
  }
  interface ObservabilityProvisions {
    fun logger(): SdkLogger             // logger separado de Core
  }

  interface EncProvisions {            // (depends on feature-enc-api)
    fun encryption(): EncryptionApi
    fun hash(): HashApi
  }
  @Scope annotation class EncScope

  interface AuthProvisions {           // (depends on feature-auth-api)
    fun auth(): AuthApi
  }
  @Scope annotation class AuthScope

  // + RegistryInfra, FeatureProvider, Resolver, Scopes per-feature

feature-core-impl/                 ← IMPLEMENTA CoreProvisions + ObservabilityProvisions
  @Singleton
  @Component
  interface CoreComponent : CoreProvisions {  // ← hereda provision methods
    @Component.Builder interface Builder {
      @BindsInstance fun config(config: SdkConfig): Builder
      @BindsInstance fun logger(logger: SdkLogger): Builder  // logger vía @BindsInstance
      fun build(): CoreComponent
    }
  }

feature-enc-impl/                  ← depende de sdk/di-contracts (CoreProvisions), NO de feature-core-impl
  @EncScope
  @Component(dependencies = [CoreProvisions::class], modules = [EncModule::class])
  internal interface EncComponent : EncProvisions {
    @Component.Builder interface Builder {
      fun core(core: CoreProvisions): Builder
      fun build(): EncComponent
    }
  }

feature-auth-impl/                 ← depende de sdk/di-contracts (CoreProvisions, EncProvisions)
  @AuthScope
  @Component(dependencies = [CoreProvisions::class, EncProvisions::class])
  internal interface AuthComponent : AuthProvisions {
    override fun auth(): AuthApi
    @Component.Builder interface Builder {
      fun core(core: CoreProvisions): Builder
      fun enc(enc: EncProvisions): Builder
      fun build(): AuthComponent
    }
  }

sdk/sdk-wiring/
  val core = DaggerCoreComponent.builder()...build()    // CoreComponent : CoreProvisions
  val enc = DaggerEncComponent.builder().core(core).build()  // acepta CoreProvisions
  val auth = DaggerAuthComponent.builder().core(core).enc(enc).build()
```

**Arquitectura del proyecto (según la técnica conceptual):**
Las features importarían **provision interfaces** (`CoreProvisions`, `EncProvisions`),
no `@Component` classes de otros feature-impl. Los Components quedan `internal`
(o públicos tipados como provision interfaces en el wiring).
(En el baseline real las features exponen **factory functions** públicas y `*FeatureId` markers;
ver nota al inicio de la sección.)

**Dependencias Gradle (esquema ilustrativo de la técnica):**

> Este bloque describe la **técnica conceptual**, no el grafo Gradle actual. En el código real
> no existe `feature-core-api`, y `sdk-wiring` no importa `DaggerCoreComponent` (importa las
> factory functions `buildEncBundle`/`buildAuthService`/… de cada `feature-*-impl`).

```
feature-auth-impl
  ├── implementation(di-contracts)          → AuthProvisions, AuthScope, CoreProvisions, EncProvisions
  ├── implementation(feature-auth-api)     → AuthApi
  ├── implementation(feature-enc-api)      → EncryptionApi (cross-feature dep)
  ✘ NO depende de feature-enc-impl, feature-core-impl

sdk-wiring
  ├── implementation(feature-core-impl)       → DaggerCoreComponent
  ├── implementation(feature-enc-impl)        → DaggerEncComponent
  ├── implementation(feature-auth-impl)       → DaggerAuthComponent
  └── api(sdk:di-contracts)                   → umbrella → all provision interfaces
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` depende solo de `sdk/di-contracts` (provision interfaces) + `:api` modules |
| R2 App no importa impl | ✅ | App ve solo facade |
| R3 Features solo ven apis | ✅ | **Provision interfaces, no Components** |
| R4 Cross-feature | ✅ | **Automático — `dependencies=[EncProvisions]` resuelve todo** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ❌ | **`when` blocks en facade crecen linealmente** |
| R7 Compile-time safety | ✅ | Dagger valida cada Component + dependencias en compilación |
| R8 Módulo wiring | ✅ | `sdk-wiring` construye en orden |

**Detalle clave — visibilidad de Components:**

Los Components son `internal` en cada `:impl`. `sdk-wiring` necesita construirlos.
Dos opciones:

```kotlin
// Opción 1: Factory function pública (Component interno)
// feature-auth:impl/
internal interface AuthComponent { ... }

fun createAuthApis(core: CoreProvisions, enc: EncProvisions): Map<Class<*>, Any> {
    val comp = DaggerAuthComponent.builder().core(core).enc(enc).build()
    return mapOf(AuthApi::class.java to comp.auth())
}

// Opción 2: Component público que extiende provision interface
// feature-auth:impl/
@Component(dependencies = [CoreProvisions::class, EncProvisions::class])
interface AuthComponent {  // público, pero tipado como AuthProvisions en sdk-wiring
    fun auth(): AuthApi
}
```

**Pro:** Cross-deps automáticas sin God Object. Compile-time safety completo. Pattern natural de Dagger multi-módulo. Features solo conocen contratos (provision interfaces).
**Contra:** El facade en `sdk-wiring` tiene `when` blocks que crecen con cada feature **y por API**. A 50+ features × 10 APIs, el facade es un archivo de 500+ líneas de wiring manual. Requiere módulo `di-contracts` adicional. **Nota**: este mismo problema aparece en O, O2, P, P2, Q y Q2 — cualquier patrón compile-time DI que exponga un dispatcher `get<T>(Class)` necesita ese `when` salvo que se genere con KSP propio. Ver Req 11 en `docs/shared/requirements.md`.

**Indicado para:** SDKs medianos (10–30 features) con muchas cross-deps, donde compile-time safety es prioritario y el equipo puede mantener el wiring central.

---

### Dagger E — Component Registry

**Compatibilidad: ALTA**

Usa la misma base de `*Api` interfaces (feature-*-api) + `*FeatureId` markers que D. La
diferencia es que cada feature provee un `ServiceEntry` en vez de requerir wiring manual en
el facade. El wiring vive en `sdk/wiring-e/`.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + ServiceEntry, ServiceRegistry (infra del registry)

feature-auth:impl/
  internal interface AuthComponent { ... }      // DaggerAuthComponent oculto
  fun buildAuthService(enc: EncryptionApi, logger: SdkLogger): AuthApi = ...  // factory pública

sdk/wiring-e/   // Entries.kt — identidad vía *FeatureId, deps vía *FeatureId
  val authEntry = ServiceEntry(
    featureId = AuthFeatureId::class.java,
    dependencies = setOf(ObservabilityFeatureId::class.java, EncFeatureId::class.java),
    build = { registry ->
      val auth = buildAuthService(
        encryption = registry.get(EncryptionApi::class.java),   // ← *Api interface
        logger = registry.get(SdkLogger::class.java),           // ← *Api interface
      )
      mapOf(AuthApi::class.java to auth)
    },
  )

  val registry = ServiceRegistry()
  registry.registerAll(listOf(observabilityEntry(), encEntry(), authEntry(), ...))  // topo-sort
```

La lambda `build` se ejecuta en el classloader de `:impl` — tiene acceso a
`DaggerAuthComponent` (código generado interno, vía `buildAuthService`). El registry solo
almacena la lambda y la ejecuta cuando toca. `sdk-wiring` nunca importa Components.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada entry en su `:impl` |
| R2 App no importa impl | ✅ | Feature enum como selector |
| R3 Features solo ven apis | ✅ | `dependencies=[...]` sobre **`*FeatureId` markers**; `build` resuelve `*Api` |
| R4 Cross-feature | ✅ | **Automático — registry + topo-sort** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ⚠️ | **Feature enum crece linealmente** |
| R7 Compile-time safety | ✅ | Dagger valida Components. Registry valida orden en init |
| R8 Módulo wiring | ✅ | `sdk-wiring` recoge entries |

**Mejora sobre D:** El facade ya no tiene `when` blocks — `registry.register(entry)` es genérico. Pero el `Feature` enum sigue creciendo y el consumidor lo ve.

**Pro:** Desacopla facade de builders Dagger. Cross-deps automáticas. El facade es estable. Components permanecen `internal`.
**Contra:** Feature enum expuesto al consumidor. El enum es un fichero central que crece. Overhead ~20 ns/lookup (negligible).

**Indicado para:** SDKs que necesitan cross-deps automáticas y un facade más limpio que D, pero donde el equipo acepta mantener un Feature enum.

---

### Dagger E2 — Auto-Init Registry

**Compatibilidad: MUY ALTA**

Misma base de `*Api` interfaces (feature-*-api) + `*FeatureId` markers que D/E. Evolución de
E: las **claves** del map `services` indexan `Service → Entry` al hacer `install()`.
`get<T>()` dispara DFS recursivo que construye solo lo necesario. Sin Feature enum.
El wiring vive en `sdk/wiring-e2/`.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + AutoServiceEntry, AutoServiceRegistry (infra)

feature-auth:impl/
  internal interface AuthComponent { ... }      // DaggerAuthComponent oculto
  fun buildAuthService(enc: EncryptionApi, logger: SdkLogger): AuthApi = ...  // factory pública

sdk/wiring-e2/   // Entries.kt
  // serviceClasses (Set) + build (Map eager) se colapsaron en UN solo map
  // services: Class → constructor por-servicio. Las claves SON los servicios.
  val authEntry = AutoServiceEntry(
    featureId = AuthFeatureId::class.java,
    dependencies = setOf(ObservabilityFeatureId::class.java, EncFeatureId::class.java),
    services = mapOf(
      AuthApi::class.java to { r ->
        buildAuthService(
          encryption = r.get(EncryptionApi::class.java),
          logger = r.get(SdkLogger::class.java),
        )
      },
    ),
  )

  val registry = AutoServiceRegistry()
  registry.installAll(allAutoEntries(context, config))
  // Consumer: registry.get<AuthApi>() — auto-builds Auth + Enc on demand
```

Cada constructor por-servicio se ejecuta dentro de `:impl` — accede a `DaggerAuthComponent`.
El registry solo ve `Class<*>` y lambdas. `sdk-wiring` nunca importa Components.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada entry en su `:impl` |
| R2 App no importa impl | ✅ | **API mínima: init() + get<T>()** |
| R3 Features solo ven apis | ✅ | Entries declaran dependencias sobre **`*FeatureId` markers**; `services` resuelve `*Api` |
| R4 Cross-feature | ✅ | **Automático — DFS recursivo on demand** |
| R5 Lean binary | ✅ | Solo `:impl` incluidos. Lazy — no construye lo que no se pide |
| R6 Escalabilidad | ✅ | **Añadir feature = 1 línea en `allAutoEntries(context, config)`. Sin enum, sin `when`** |
| R7 Compile-time safety | ✅ | Dagger valida Components. DFS valida dependencias en runtime |
| R8 Módulo wiring | ✅ | `sdk-wiring` recoge entries con `allAutoEntries(context, config)` |

**Cómo mapea a la arquitectura api/impl/integration:**

```
sdk/di-contracts/
  → AutoServiceEntry, AutoServiceRegistry (infra neutra)
  → @EncScope, @AuthScope... (scopes per-feature)

feature-*-api/
  → EncryptionApi, AuthApi... (interfaces públicas)

feature-auth-impl/
  → AuthComponent (internal) + buildAuthService(...) (factory pública)
  → AuthFeatureId (marker neutro) + authAutoEntry (AutoServiceEntry — solo data + lambda)
  → depends on: feature-auth-api, feature-enc-api (EncryptionApi), observability-api (SdkLogger)

sdk/wiring-e2/
  → depends on: ALL feature-*-impl
  → fun allAutoEntries(context, config) = listOf(observabilityAutoEntry(), encAutoEntry(), authAutoEntry(), ...)
  → object MySdk {
        fun init(context: Context, config: SdkConfig) {
            allAutoEntries(context, config).forEach { registry.install(it) }
        }
        inline fun <reified T> get(): T = registry.get(T::class.java)
    }

sample-multimodule/
  → depends on: wiring-e2 (implementation), feature-*-api
  → MySdk.init(context, config)
  → val auth: AuthApi = MySdk.get()  // auto-builds Observability + Enc + Auth
```

**Por qué E2 encaja naturalmente:**

E2 separa declaración (entry = data) de construcción (lambda ejecutada en `:impl`).
El Component es `internal`. El entry es público pero no expone tipos Dagger — solo
`Class<*>`, `Set<Class<*>>` y lambdas. `sdk-wiring` nunca necesita `import DaggerAuthComponent`.

**Pro:**
- La API más limpia para el consumidor: `init()` + `get<T>()`.
- Sin Feature enum — el consumidor no elige features, pide servicios.
- Lazy real — `get<AuthApi>()` construye Auth + sus deps, nada más.
- Añadir feature 51 = un entry + una línea en `allAutoEntries(context, config)`.
- Compile-time safety por Component individual.
- Components `internal` — máximo aislamiento.

**Contra:**
- `allAutoEntries(context, config)` es un punto central (aunque solo crece en 1 línea por feature).
- DFS resuelve en runtime — si una dependencia no fue installed, falla en runtime.
- ~7,068 ns overhead vs D en init cold (negligible: 0.0004 frames).
- 2 clases de infraestructura propias (AutoServiceEntry, AutoServiceRegistry).
- Requiere `sdk/di-contracts/` (infra registry neutra) + un `*FeatureId` marker por feature.

**Indicado para:** SDKs que escalan a 50+ features con cross-deps abundantes. El approach Dagger que mejor mapea a esta arquitectura.

---

### Dagger G — Factory Functions

**Compatibilidad: ALTA**

Misma base de `*Api` interfaces (feature-*-api) + (para multi-servicio) un **Bundle local**
por feature que D/E/E2. Cada feature-impl expone una **factory function** pública
(`buildEncBundle(logger): EncBundle`, `buildAuthService(enc, logger): AuthApi`) que encapsula
la construcción del `DaggerXxxComponent`. El Component queda `internal` — el wiring module
nunca lo importa. El wiring usa el mismo patrón lazy `ensure*()` que D, pero llama
factory functions en vez de builders Dagger.

```kotlin
sdk/di-contracts/
  // (G no usa di-contracts; cada feature define su Bundle local + factory pública)

feature-enc-impl/
  internal interface EncComponent { ... }            // DaggerEncComponent oculto
  interface EncBundle { fun encryption(): EncryptionApi; fun hash(): HashApi }  // handle multi-servicio

  // Factory function pública — Component oculto
  fun buildEncBundle(logger: SdkLogger): EncBundle =
    DaggerEncComponent.builder().logger(logger).build()

feature-auth-impl/
  internal interface AuthComponent { ... }

  fun buildAuthService(enc: EncryptionApi, logger: SdkLogger): AuthApi =
    DaggerAuthComponent.builder().encryption(enc).logger(logger).build().auth()

sdk/wiring-g/
  // @Volatile + synchronized(lock) para thread-safety; el logger vive en _logger
  private val lock = Any()
  @Volatile private var _enc: EncBundle? = null

  private fun ensureEnc(): EncBundle {
    _enc?.let { return it }
    synchronized(lock) { return _enc ?: buildEncBundle(_logger).also { _enc = it } }
  }

  private fun ensureAuth(): AuthApi {
    _auth?.let { return it }
    synchronized(lock) {
      _auth?.let { return it }
      val enc = ensureEnc()
      return buildAuthService(enc.encryption(), _logger).also { _auth = it }
    }
  }
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` compila solo — Component `internal` |
| R2 App no importa impl | ✅ | App ve solo facade |
| R3 Features solo ven apis | ✅ | **`*Api` interfaces (+ Bundle local), no Components** |
| R4 Cross-feature | ✅ | **Automático — factory functions reciben `*Api` interfaces** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ❌ | **`ensure*()` en facade crecen linealmente (igual que D)** |
| R7 Compile-time safety | ✅ | Dagger valida cada Component + dependencias en compilación |
| R8 Módulo wiring | ✅ | `wiring-g` llama factory functions en orden |

**Diferenciador vs D:** En D, `sdk-wiring` importa `DaggerXxxComponent` directamente
(el Component es público o visible). En G, el Component es `internal` y cada feature-impl
solo expone una factory function. El wiring module tiene menos acoplamiento a tipos Dagger.

**Diferenciador vs E2:** E2 usa un registry con auto-discovery (DFS on-demand) que
elimina la necesidad de ordenar dependencias manualmente. G no tiene registry — el wiring
module ordena manualmente, igual que D. A 50+ features, G tiene la misma limitación
de escalabilidad que D.

**Pro:** Components 100% `internal`. Máximo encapsulamiento de Dagger. Sin registry overhead. Zero clases de infraestructura propias. Resolución directa (campo, no HashMap).
**Contra:** El facade crece linealmente con cada feature (igual que D). El wiring module conoce el orden de dependencias. Para 50+ features, el facade es verbose. No hay auto-discovery.

**Indicado para:** SDKs medianos (10–30 features) donde el encapsulamiento de Components es prioritario y el equipo prefiere simplicidad (sin registry) a cambio de wiring manual.

---

### Dagger H — Auto-Discovery FeatureProviders

**Compatibilidad: MUY ALTA**

Evolución de G que elimina la necesidad de editar el wiring module al añadir features.
Cada feature-impl declara un `FeatureProvider` (~8 líneas, `flavor = Flavor.DAGGER`) cuyo
mapa `services` publica un constructor por servicio; las dependencias quedan implícitas
dentro de cada constructor. El resolver construye la cadena automáticamente vía DFS:
`r.get(EncryptionApi::class.java)` dentro de un constructor dispara la construcción recursiva.

Usa factory functions de G internamente (`buildEncBundle`, `buildAuthService`). Zero
`@Suppress("UNCHECKED_CAST")` — todas las conversiones usan `Class.cast()`.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + FeatureProvider, Resolver, RegistryInfra (infra)

feature-enc-impl/
  internal interface EncBundle { fun encryption(): EncryptionApi; fun hash(): HashApi }

  // Factory function (de G) — DaggerEncComponent oculto
  fun buildEncBundle(logger: SdkLogger): EncBundle =
    DaggerEncComponent.builder().logger(logger).build()

  // FeatureProvider — services map, dependencias implícitas vía r.get(...)
  class EncProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER
    // Ambos servicios salen de UN @EncScope component; el memo lo construye una vez
    // y lo comparte entre las dos factories (H eager lo cachea de todos modos).
    private val bundle = SharedComponent<EncBundle>()
    override val services = mapOf(
      EncryptionApi::class.java provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
      HashApi::class.java        provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
    )
  }

feature-auth-impl/
  class AuthProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER
    private val auth = SharedComponent<AuthApi>()
    override val services = mapOf(
      AuthApi::class.java provides { r ->
        auth { buildAuthService(r.get(EncryptionApi::class.java), r.get(SdkLogger::class.java)) }
      },
    )
  }

sdk/wiring-h/
  // Wiring INMUTABLE — descubre providers (ServiceLoader filtrado por Flavor.DAGGER), registra, done
  val resolver = Resolver()
  ServiceLoader.load(FeatureProvider::class.java)
    .filter { it.flavor == Flavor.DAGGER }
    .forEach { resolver.register(it) }
  // Consumer: resolver.get<AuthApi>() — auto-builds Auth + Enc on demand
```

El wiring module (`wiring-h`) no tiene `when` blocks, no tiene `ensureXxx()`, no requiere
edición al añadir features. Solo descubre providers y los registra.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` compila solo — Component `internal` |
| R2 App no importa impl | ✅ | API mínima: `init()` + `get<T>()` |
| R3 Features solo ven apis | ✅ | **`*Api` interfaces, no Components** |
| R4 Cross-feature | ✅ | **Automático — DFS vía `resolver.get()`** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ✅ | **Wiring inmutable — zero edición central** |
| R7 Compile-time safety | ⚠️ | Dagger valida cada Component, pero **provider faltante es error runtime** |
| R8 Módulo wiring | ✅ | `wiring-h` descubre y registra providers |

**Diferenciador vs G:** G requiere wiring manual (`ensure*()` con orden explícito de
dependencias) — el facade crece linealmente con cada feature. H elimina ese wiring:
cada provider declara sus dependencias implícitamente y el resolver las construye
automáticamente. El wiring module es inmutable.

**Diferenciador vs E2:** E2 usa `AutoServiceEntry`, cuyas **claves del map `services`**
(`Class<*>`) indexan Service -> Entry. H usa `FeatureProvider` con dependencias
implícitas dentro de los constructores por-servicio. Ambos comparten ahora la misma forma
de contrato (`services: Map<Class<*>, (...) -> Any>`); H tiene menos boilerplate (~8
líneas vs ~15 de E2) y zero `@Suppress("UNCHECKED_CAST")`. Ambos escalan a 50+ sin editar
el facade.

**Pro:**
- Wiring module inmutable — zero edición al añadir features.
- Menos código de wiring que cualquier otro pattern (~50 líneas).
- FeatureProviders autocontenidos (~8 líneas cada uno).
- Components 100% `internal` (hereda de G).
- Zero `@Suppress("UNCHECKED_CAST")`.
- DFS resolver — dependencias se construyen on-demand.

**Contra:**
- ~79x más lento en init que G (95,870 ns vs 1,214 ns) — overhead de ServiceLoader + ConcurrentHashMap + registro de providers.
- Provider faltante es error runtime (no compile-time a nivel de grafo completo).
- Requiere `sdk/di-contracts/` (= D/E/E2/G).
- JVM exclusivo (Dagger).

**Indicado para:** Equipos grandes (10+) y SDKs corporativos donde zero edición central
importa más que sub-microsegundo de init. El approach Dagger con menor fricción al añadir features.

---

### Pattern I — FeatureProviders Flavor.PURE (Zero DI Framework)

**Compatibilidad: MUY ALTA**

Usa el mismo Resolver y mecanismo DFS que H. La diferencia fundamental: cada feature-impl
construye sus servicios vía **inyección directa por constructor** — sin Dagger, sin Koin,
sin ningún framework DI. Cada feature declara un `FeatureProvider` con `flavor = Flavor.PURE`
que encapsula la construcción manual; el wiring lo descubre vía ServiceLoader filtrando por
ese flavor.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + FeatureProvider, Resolver, RegistryInfra (infra)

feature-enc-impl/
  // Sin @Component — construcción directa por constructor en cada factory por-servicio.
  class EncPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE
    override val services = mapOf(
      EncryptionApi::class.java provides { r -> DefaultEncryptionService(r.get(SdkLogger::class.java)) },
      HashApi::class.java provides { DefaultHashService() },
    )
  }

sdk/wiring-i/
  // Idéntico a wiring-h — Resolver + ServiceLoader filtrado por Flavor.PURE
  val resolver = Resolver()
  ServiceLoader.load(FeatureProvider::class.java)
    .filter { it.flavor == Flavor.PURE }
    .forEach { resolver.register(it) }
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` compila solo — sin codegen |
| R2 App no importa impl | ✅ | API mínima: `init()` + `get<T>()` |
| R3 Features solo ven apis | ✅ | **`*Api` interfaces, no implementaciones** |
| R4 Cross-feature | ✅ | **Automático — DFS vía `resolver.get()`** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ✅ | **Wiring inmutable — zero edición central** |
| R7 Compile-time safety | ⚠️ | Sin framework que valide — provider faltante es error runtime |
| R8 Módulo wiring | ✅ | `wiring-i` descubre y registra providers |

**Diferenciador vs H:** H usa Dagger Components internamente (codegen en cada feature-impl).
I elimina completamente el framework DI — la construcción es `new DefaultXxxService(deps...)`.
Zero codegen, zero anotaciones, build más rápido. Ideal cuando la complejidad del grafo
interno de cada feature no justifica un framework DI.

**Pro:**
- Zero dependencias de framework DI — ni Dagger ni Koin.
- Build más rápido (sin codegen KSP/kapt).
- Wiring module inmutable (hereda de H).
- DFS resolver — dependencias se construyen on-demand.
- Máxima transparencia: el código de construcción es explícito.

**Contra:**
- Sin validación compile-time del grafo (igual que H a nivel de resolver).
- Construcción manual puede ser verbose para features con muchas dependencias internas.
- No hay scope management automático (singletons manuales).

**Indicado para:** SDKs donde se quiere eliminar toda dependencia de frameworks DI
sin sacrificar auto-discovery. Features con grafos internos simples (pocos objetos por feature).

---

### Pattern J — FeatureProviders Flavor.KI (kotlin-inject / KSP)

**Compatibilidad: MUY ALTA**

Usa el mismo Resolver y mecanismo DFS que H e I. Cada feature-impl declara un
`FeatureProvider` con `flavor = Flavor.KI` que internamente construye un **kotlin-inject
Component** generado por KSP. kotlin-inject es compile-time safe como Dagger, pero nativo de
Kotlin y KMP-ready. El wiring lo descubre vía ServiceLoader filtrando por ese flavor.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + FeatureProvider, Resolver, RegistryInfra (infra)

feature-enc-impl/
  // kotlin-inject Component — generado por KSP, interno al feature.
  @EncKIScope @Component
  internal abstract class KIEncComponent(@get:Provides val logger: SdkLogger) {
    abstract val encryption: EncryptionApi
    abstract val hash: HashApi
  }

  class EncKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI
    // Ambos servicios salen de UN @EncKIScope KIEncComponent; el memo lo construye
    // una vez y lo comparte entre las dos factories (J eager lo construye una vez).
    private val component = SharedComponent<KIEncComponent>()
    override val services = mapOf(
      EncryptionApi::class.java provides { r -> component { KIEncComponent::class.create(logger = r.get(SdkLogger::class.java)) }.encryption },
      HashApi::class.java        provides { r -> component { KIEncComponent::class.create(logger = r.get(SdkLogger::class.java)) }.hash },
    )
  }

sdk/wiring-j/
  // Idéntico a wiring-h/i — Resolver + ServiceLoader filtrado por Flavor.KI
  val resolver = Resolver()
  ServiceLoader.load(FeatureProvider::class.java)
    .filter { it.flavor == Flavor.KI }
    .forEach { resolver.register(it) }
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada `:impl` compila solo — KSP per-module |
| R2 App no importa impl | ✅ | API mínima: `init()` + `get<T>()` |
| R3 Features solo ven apis | ✅ | **`*Api` interfaces, no Components** |
| R4 Cross-feature | ✅ | **Automático — DFS vía `resolver.get()`** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ✅ | **Wiring inmutable — zero edición central** |
| R7 Compile-time safety | ✅ | **kotlin-inject valida cada Component en compilación (KSP)** |
| R8 Módulo wiring | ✅ | `wiring-j` descubre y registra providers |

**Diferenciador vs H:** H usa Dagger (kapt/KSP2) — JVM only. J usa kotlin-inject (KSP) —
KMP-ready. Ambos tienen compile-time safety per-Component.

**Diferenciador vs I:** I no tiene framework — construcción manual. J tiene kotlin-inject
que valida el grafo interno de cada feature en compilación.

**Pro:**
- Compile-time safety per-Component (como Dagger, pero KMP-ready).
- KSP nativo — compatible con Kotlin Multiplatform.
- Wiring module inmutable (hereda de H).
- DFS resolver — dependencias se construyen on-demand.
- Kotlin-idiomatic: constructor injection nativo.

**Contra:**
- kotlin-inject es menos maduro que Dagger (ecosistema más pequeño).
- Provider faltante a nivel de resolver es error runtime (igual que H e I).
- Requiere KSP — overhead de build similar a Dagger con KSP2.

**Indicado para:** SDKs KMP que necesitan compile-time safety per-Component y auto-discovery.
Alternativa directa a Dagger H cuando se requiere soporte multiplataforma.

---

### Pattern K -- AndroidManifest Metadata Discovery (Firebase-style)

**Compatibilidad: MUY ALTA**

Usa el mismo Resolver y mecanismo DFS que H, I y J. La diferencia fundamental: el
descubrimiento de providers no usa `ServiceLoader` + `META-INF/services/`, sino
entradas `<meta-data>` en un `<service>` dummy del AndroidManifest.xml. El manifest
merger de Gradle/AGP agrega las entradas de cada feature-impl automaticamente.

Reutiliza los mismos `FeatureProvider` que Pattern H -- solo cambia el mecanismo
de discovery. Requiere `Context` en `init(context, config)`.

```kotlin
sdk/di-contracts/
  // *Api interfaces (feature-*-api) + *FeatureId markers + FeatureProvider, Resolver (infra) — mismos que H

feature-enc-impl/
  // Mismos FeatureProviders que H — sin cambios (flavor = Flavor.DAGGER)
  class EncProvider : FeatureProvider() { override val flavor = Flavor.DAGGER; override val services = mapOf(...) }

  // AndroidManifest.xml — 1 entrada meta-data
  <service android:name="com.grinwich.sdk.wiring.k.ComponentDiscoveryService">
    <meta-data android:name="com.grinwich.sdk.providers:com.grinwich.sdk.feature.enc.EncProvider"
               android:value="" />
  </service>

sdk/wiring-k/
  // ComponentDiscovery lee meta-data via PackageManager
  object MultiModuleSdkK : MultiModuleSdkApi {
      private val resolver = Resolver(allowlist = ProviderAllowlist.strict(KApprovedProviders.FQNS))
      override fun init(context: Context, config: SdkConfig) {
          // Context + SdkConfig entran como SyntheticFeatureProvider (no hay resolver.init())
          resolver.register(SyntheticFeatureProvider(mapOf(
              SdkConfig::class.java to config,
              Context::class.java to context.applicationContext,
          )))
          ComponentDiscovery.discover(context).forEach { resolver.register(it) }
          _initialized = true
      }
      override fun <T : Any> get(clazz: Class<T>): T = resolver.get(clazz)
  }
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilacion aislada | ✅ | Cada `:impl` compila solo -- Component `internal` |
| R2 App no importa impl | ✅ | API minima: `init(context, config)` + `get<T>()` |
| R3 Features solo ven apis | ✅ | **`*Api` interfaces, no Components** |
| R4 Cross-feature | ✅ | **Automatico -- DFS via `resolver.get()`** |
| R5 Lean binary | ✅ | Solo los `:impl` incluidos |
| R6 Escalabilidad | ✅ | **Wiring inmutable -- zero edicion central** |
| R7 Compile-time safety | ⚠️ | Dagger valida cada Component, pero **provider faltante es error runtime** |
| R8 Modulo wiring | ✅ | `wiring-k` descubre via manifest y registra providers |

**Diferenciador vs H:** H usa `ServiceLoader` para descubrir providers via
`META-INF/services/`. K usa `PackageManager.getServiceInfo()` para leer
`<meta-data>` del AndroidManifest.xml mergeado. Los mismos `FeatureProvider`
funcionan en ambos patrones sin cambios -- solo cambia el mecanismo de discovery.

**Diferenciador vs H/I/J:** Todos los patrones multi-modulo reciben `context` via
la interfaz `MultiModuleSdkApi`, pero K es el unico que lo necesita internamente
(para `PackageManager`). H/I/J usan ServiceLoader y no dependen del `context`
recibido.

**Pro:**
- Wiring module inmutable -- zero edicion al anadir features.
- Reutiliza los mismos FeatureProviders que H (zero codigo nuevo por feature).
- Firebase-style -- patron familiar en el ecosistema Android.
- Sin META-INF/services -- alternativa para entornos donde ServiceLoader es problematico.
- DFS resolver -- dependencias se construyen on-demand.

**Contra:**
- Necesita Android Context internamente -- `PackageManager` requiere `context` para leer el manifest.
- Android exclusivo -- PackageManager no existe fuera de Android.
- Overhead de init mayor que H (~210,826 ns vs ~95,870 ns).
- Service dummy en manifest -- boilerplate adicional.

**Indicado para:** SDKs Android-only donde se prefiere manifest metadata sobre
ServiceLoader para el auto-descubrimiento de features. Util en entornos donde
ServiceLoader presenta problemas (custom classloaders, ProGuard agresivo).

---

### Koin — Service Locator

**Compatibilidad: MUY ALTA (diseñado para este patrón)**

```
feature-auth:impl/
  fun authModule() = module {
    single<AuthApi> { DefaultAuthApi(get(), get()) }
  }

sdk-wiring/
  fun sdkModules() = listOf(
    coreModule(), encryptionModule(), authModule(),
    storageModule(), syncModule(), analyticsModule(),
  )

  object MySdk {
    private lateinit var koin: KoinApplication
    fun init(config: SdkConfig) {
      koin = koinApplication { modules(sdkModules()) }
    }
    inline fun <reified T : Any> get(): T = koin.koin.get()
  }
```

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1 Compilación aislada | ✅ | Cada módulo Koin en su `:impl` |
| R2 App no importa impl | ✅ | `MySdk.get<T>()` devuelve interfaz |
| R3 Features solo ven apis | ✅ | `get()` resuelve interfaces — zero imports de otros impl |
| R4 Cross-feature | ✅ | **Automático — `get()` desde el mismo grafo** |
| R5 Lean binary | ✅ | Solo `:impl` incluidos |
| R6 Escalabilidad | ✅ | **Añadir feature = 1 función módulo + 1 línea en `sdkModules()`** |
| R7 Compile-time safety | ❌ | **Resolución runtime. Errores en runtime** |
| R8 Módulo wiring | ✅ | `sdk-wiring` lista módulos |

**Opción avanzada: auto-discovery**

Con `Class.forName` o `@EagerInit`, Koin puede descubrir módulos sin listarlos:

```kotlin
// Cada :impl registra su módulo con una convención
// sdk-wiring descubre todos los que están en classpath
ServiceLoader.load(KoinModuleProvider::class.java)
  .forEach { modules.add(it.module()) }
```

Esto elimina incluso `sdkModules()` — verdadero Nivel 2 de aislamiento.

**Pro:**
- El approach que MEJOR mapea a api/impl/integration. Zero fricción.
- Cross-deps automáticas sin God Object, sin registry, sin enum.
- KMP completo (iOS, macOS, Desktop, JS).
- Auto-discovery posible — Nivel 2 de aislamiento.
- Build rápido (zero codegen).

**Contra:**
- **No compile-time safety.** Si `feature-encryption:impl` no está en classpath, `get<EncryptionApi>()` crashea en runtime.
- Mitigación: `checkModules()` en tests — pero es test-time, no compile-time.
- Overhead runtime: ~50,332 ns init cold, ~700 ns resolve (vs ~7.6 ns Dagger).
- En una app real, irrelevante (< 0.003 frames).

**Indicado para:** SDKs de cualquier tamaño, especialmente:
- SDKs KMP (cross-platform obligatorio).
- Equipos que priorizan velocidad de desarrollo sobre compile-time safety.
- SDKs con 50+ features — escala trivialmente.
- Cuando la app consumidora también usa Koin.

---

### Hybrid — Koin SDK + Dagger App

**Compatibilidad: MUY ALTA**

Idéntico a Koin internamente. La diferencia es que la app consumidora usa Dagger
y un `@Component` bridge conecta servicios del SDK al grafo Dagger de la app.

| Requisito | Cumple | Nota |
|-----------|--------|------|
| R1-R6 | = Koin | El SDK internamente es Koin — mismas propiedades |
| R7 Compile-time safety | ⚠️ | SDK: runtime. Bridge: compile-time (Dagger valida @Provides) |
| R8 Módulo wiring | ✅ | `sdk-wiring` (Koin) + bridge Dagger en la app |

**Pro:** Máxima flexibilidad — SDK KMP con Koin, apps Dagger con bridge.
**Contra:** Dos contenedores runtime. Un `@Provides` por servicio en el bridge. Puente unidireccional (app ← SDK).

**Indicado para:** SDKs que deben ser consumidos por apps Dagger existentes sin forzar migración a Koin.

---

## Resumen de Compatibilidad

| Approach | Compat. | R1 Compile aislado | R2 App aislada | R3 Api-only | R4 Cross-deps | R5 Lean binary | R6 Escala 50+ | R7 Compile-safe | R8 Wiring |
|----------|---------|---------------------|----------------|-------------|---------------|----------------|---------------|-----------------|-----------|
| **A** | 🔴 Baja | ⚠️ | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ | ✅ |
| **B** | 🟡 Media | ✅ | ✅ | ✅ | ⚠️ | ✅ | ❌ | ✅ | ✅ |
| **C** | 🟡 Media | ✅ | ✅ | ✅ | ⚠️ | ✅ | ⚠️ | ⚠️ | ✅ |
| **D** | 🟢 Alta | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ | ✅ |
| **E** | 🟢 Alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ | ✅ |
| **E2** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| **G** | 🟢 Alta | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ | ✅ |
| **H** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ |
| **H2** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ |
| **I** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ |
| **J** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| **K** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ |
| **L** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ |
| **M** | 🟢 Alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ❌ | ✅ |
| **N** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ |
| **O** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ❌ | ✅ |
| **O2** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ❌ | ✅ |
| **P** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ⚠️ | ✅ |
| **P2** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ⚠️ | ✅ |
| **Q** | 🟡 Media-alta | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ | ✅ |
| **Q2** | 🟡 Media-alta | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ | ✅ |
| **Koin** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ |
| **Hybrid** | 🟢 Muy alta | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ |

---

## Detalle de Limitaciones a Escala

### ¿Qué crece linealmente al añadir features y APIs?

La escalabilidad tiene **dos ejes** que la mayoría de comparativas confunden:

- **Eje feature**: ¿añadir una feature nueva requiere editar wiring central?
- **Eje API**: ¿añadir una API nueva requiere editar el dispatcher `get<T>(Class)` del facade?

Un patrón puede ser zero-touch en un eje y manual en el otro. Ver `docs/shared/requirements.md` Req 6 (grafo) y Req 11 (facade) para la definición completa.

| Approach | Crece por feature | Crece por API en facade | Impacto a 50 feats × 10 APIs |
|----------|-------------------|-------------------------|-------------------------------|
| **A** | Lista `modules=[...]` en @Component | `when` en facade | Anotación 50 líneas + 500 ramas |
| **B** | Interfaces CoreApis | `when` en facade | God Object + 500 ramas |
| **C** | Archivos META-INF (auto) | `when (serviceClass)` por Component (5 lugares) | 50 archivos + 500 ramas distribuidas |
| **D** | `when` blocks en facade (1 sitio sirve a ambos ejes) | mismo `when` | Facade de 500+ líneas |
| **E** | Feature enum + `when` blocks | mismo `when` | Enum 50 entries + 500 ramas |
| **E2** | `allAutoEntries(context, config)` list (semi-central) | Nada — registry HashMap | 1 línea/feature, 0 por API |
| **G** | `ensure*()` en facade | `when` en facade | Doble crecimiento (50 ensure + 500 ramas) |
| **H** | Nada — ServiceLoader auto | Nada — Resolver HashMap | **Zero edición end-to-end** |
| **H2** | Nada — ServiceLoader auto | Nada — Resolver HashMap (factory lazy por servicio) | **Zero edición end-to-end** |
| **I** | Nada — ServiceLoader auto | Nada — Resolver HashMap | **Zero edición end-to-end** |
| **J** | Nada — ServiceLoader auto | Nada — Resolver HashMap | **Zero edición end-to-end** |
| **K** | Nada — AndroidManifest merge | Nada — Resolver HashMap | **Zero edición end-to-end** |
| **L** | Nada — ServiceLoader auto | Nada — `koin.get(clazz)` nativo | **Zero edición end-to-end** |
| **M** | `loadModules()` cascada manual | Nada — `koin.get(clazz)` nativo | 1 línea por feature en cascada |
| **N** | Nada — sweet-spi auto | Nada — `koin.get(clazz)` nativo | **Zero edición end-to-end** (KMP) |
| **O** | Nada — `@ContributesTo` (Metro compiler plugin) | `when` en facade | **0 features, 500 ramas en facade** |
| **O2** | Nada — `@ContributesTo` (Metro compiler plugin) | `when` en facade | **0 features, 500 ramas en facade** |
| **P** | Nada — `@ContributesTo` (kotlin-inject-anvil KSP merge) | `when` en facade | **0 features, 500 ramas en facade** |
| **P2** | Nada — `@ContributesTo` (kotlin-inject-anvil KSP merge) | `when` en facade | **0 features, 500 ramas en facade** |
| **Q** | Lista `modules=[...]` en @Component | `when` en facade | 50 modules + 500 ramas |
| **Q2** | Lista `modules=[...]` en @Component | `when` en facade | 50 modules + 500 ramas |
| **Koin** | `sdkModules()` list | Nada — `koin.get()` nativo | 1 línea por feature, 0 por API |
| **Hybrid** | = Koin + bridge @Provides en app | Nada en SDK; bridge crece en app | 1 línea/feature SDK + 1 línea/servicio bridge |

**Mitigación para O/O2/P/P2/Q/Q2**: el `when` del facade puede generarse con un procesador
KSP propio que lea el componente (~200 LOC). Eso convierte estos patrones en zero-touch
end-to-end también. Coste: mantener el procesador. Ver Req 11 en `docs/shared/requirements.md`.

### ¿Qué rompe la arquitectura a escala?

```
                     ┌─────────────────────────────────────────────────┐
                     │  ZERO EDICIÓN END-TO-END (escala perfectamente) │
                     │                                                 │
                     │  H  H2  I  J  K  L  N                           │
                     │  (Resolver-based o Koin nativo, ambos ejes auto)│
                     └─────────────────────────────────────────────────┘

      ┌──────────────────────────────────────────────────┐
      │  1 LÍNEA CENTRAL POR FEATURE (manejable)         │
      │                                                  │
      │  E2  M  Koin  Hybrid                             │
      │  (allEntries / loadModules / sdkModules)         │
      └──────────────────────────────────────────────────┘

         ┌─────────────────────────────────────────────────────────┐
         │  GRAFO AUTO, FACADE MANUAL (mitigable con KSP codegen)  │
         │                                                         │
         │  O  O2  P  P2                                           │
         │  (Metro / kotlin-inject-anvil — facade `when` crece     │
         │   linealmente por API; sin KSP propio, 500 ramas a 50×10)│
         └─────────────────────────────────────────────────────────┘

   ┌───────────────────────────────────────────────────┐
   │  DOBLE CRECIMIENTO (feature + API)                │
   │                                                   │
   │  D  G  Q  Q2                                      │
   │  (when blocks o ensure*() Y modules en @Component)│
   └───────────────────────────────────────────────────┘

 ┌─────────────────────────────────────────────────┐
 │  NO ESCALA POR ARQUITECTURA                     │
 │                                                 │
 │  A (sin lean binary)                            │
 │  B (God Object CoreApis)                        │
 │  C (errores silenciosos en META-INF + 5 whens)  │
 │  E (Feature enum expuesto al consumidor)        │
 └─────────────────────────────────────────────────┘
```

---

## Visibilidad de Components: El Detalle Gradle

**Implementado en:** `feature-*-impl/`, `sdk/sdk-wiring/` (D), `sdk/wiring-e/` (E), `sdk/wiring-e2/` (E2), `sdk/wiring-g/` (G), `sdk/wiring-h/` (H), `sdk/wiring-h2/` (H2), `sdk/wiring-i/` (I), `sdk/wiring-j/` (J), `sdk/wiring-k/` (K), `sdk/wiring-l/` (L), `sdk/wiring-m/` (M), `sdk/wiring-n/` (N), `sdk/wiring-o/` (O), `sdk/wiring-o2/` (O2), `sdk/wiring-p/` (P), `sdk/wiring-p2/` (P2), `sdk/wiring-q/` (Q), `sdk/wiring-q2/` (Q2), `sample-multimodule/`

En la arquitectura api/impl, `sdk-wiring` necesita construir `DaggerAuthComponent`.
¿El Component de `feature-auth-impl` debe ser público?

### Solución implementada: Component `internal` + factory function pública

**Código real** — ver `feature-auth-impl/AuthComponent.kt`:

```kotlin
// feature-auth-impl — Component completamente interno (DaggerAuthComponent oculto)
@AuthScope
@Component(modules = [AuthModule::class])
internal interface AuthComponent {
    fun auth(): AuthApi
    @Component.Builder interface Builder {
        @BindsInstance fun encryption(enc: EncryptionApi): Builder
        @BindsInstance fun logger(logger: SdkLogger): Builder
        fun build(): AuthComponent
    }
}

// Factory pública que oculta el Component — recibe *Api interfaces, devuelve *Api
fun buildAuthService(enc: EncryptionApi, logger: SdkLogger): AuthApi =
    DaggerAuthComponent.builder().encryption(enc).logger(logger).build().auth()
```

El wiring nunca importa `DaggerAuthComponent`: solo invoca `buildAuthService(...)` y
almacena el resultado como `AuthApi` (la interfaz de `feature-auth-api`). El resto del
código solo ve el contrato `*Api`.

**Código real** — ver `sdk/sdk-wiring/MultiModuleSdk.kt`:

```kotlin
// sdk-wiring — @Volatile + synchronized(lock) para thread-safety; el logger vive en _logger
@Volatile private var _auth: AuthApi? = null

private fun ensureAuth(): AuthApi {
    _auth?.let { return it }
    synchronized(lock) {
        _auth?.let { return it }
        val enc = ensureEnc()
        return buildAuthService(enc.encryption(), _logger).also { _auth = it }
    }
}
```

### Alternativa: Component público (sin factory)

```kotlin
// feature-auth-impl — Component público; el wiring importaría DaggerAuthComponent directamente
@AuthScope
@Component(modules = [AuthModule::class])
interface AuthComponent {
    fun auth(): AuthApi
    @Component.Builder interface Builder { ... }
}
```

**Pro:** Sin boilerplate de factory por feature.
**Contra:** El wiring se acopla a tipos Dagger (`DaggerAuthComponent`) — el Component deja de ser `internal`.

El patrón con factory function (Component `internal`) es el que implementan el baseline (D)
y Pattern G (`sdk/wiring-g/`): el wiring llama `buildAuthService(enc.encryption(), _logger)`
en vez de `DaggerAuthComponent.builder()`. Ver sección
[Dagger G — Factory Functions](#dagger-g--factory-functions) para el análisis completo.

### Alternativa: Entry con build lambda (E2 natural)

```kotlin
// feature-auth-impl — Component interno; entry público vive en wiring-e2/Entries.kt
internal interface AuthComponent { ... }

val authEntry = AutoServiceEntry(
    featureId = AuthFeatureId::class.java,
    dependencies = setOf(ObservabilityFeatureId::class.java, EncFeatureId::class.java),
    services = mapOf(
        AuthApi::class.java to { r ->
            buildAuthService(
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    ),
)
```

**Pro:** El Component es `internal`. La lambda se ejecuta en `:impl` — accede al código generado.
**Contra:** El entry declara dependencias vía `*FeatureId` markers (no como tipos Component usables); el orden se resuelve por DFS en runtime.

**E2 encaja naturalmente** porque su diseño separa declaración (entry) de construcción (lambda).

---

## Matriz de Decisión

| Escenario | Approach recomendado | Alternativa |
|-----------|---------------------|-------------|
| SDK KMP (iOS + Android + Desktop) | **Koin** | Hybrid (si app usa Dagger) |
| SDK Android-only, < 15 features, independientes | **D** o **G** | B (si zero cross-deps) |
| SDK Android-only, 15–30 features, con cross-deps | **G** o **E** | E2 (si quieres futuro-proof) |
| SDK Android-only, 30+ features, cross-deps pesadas | **E2** o **H** | Koin (si compile-time no es crítico) |
| SDK Android-only, 50+ features | **E2**, **H**, **K** o **Koin** | Híbrido (ambos mundos) |
| SDK Android-only, manifest-based discovery | **K** | H (si ServiceLoader es aceptable) |
| SDK KMP, compile-time safety + auto-discovery | **J** | I (si compile-time no es crítico) |
| Zero framework DI, grafos internos simples | **I** | J (si se quiere compile-time safety) |
| App consumidora usa Dagger, SDK debe ser KMP | **Hybrid** | J (kotlin-inject nativo KMP) |
| Máxima compile-time safety, < 20 features | **D** / **G** | — |
| Equipos grandes (10+), zero edición central | **H**, **I**, **J** o **K** | E2 (si se acepta allAutoEntries(context, config)) |
| Encapsulamiento máximo de Components (internal) | **G**, **H**, **I**, **J**, **K** o **E2** | — |
| Máxima velocidad de desarrollo | **Koin** | — |
| Features 100% independientes (zero cross-deps) | **B** | C (si auto-discovery importa) |

---

## Implementacion Real: Per-Feature Contracts

### Estructura de sdk/di-contracts

`sdk/di-contracts/` es **neutro**: contiene solo la infraestructura DI (contratos +
registries) y los scopes per-feature. NO importa ningun tipo de `sdk/api` ni de los
`feature-*-api`. Cada feature-impl publica sus servicios como `*Api` interfaces (definidas en
su `feature-*-api`) y se identifica en los registries keyed-by-feature mediante un `*FeatureId`
marker neutro que define en su propio modulo.

```
sdk/di-contracts/
  → FeatureContribution, FeatureProvider (con Flavor), SyntheticFeatureProvider
  → Resolver (eager/lazy, DFS)
  → RegistryInfra: ServiceEntry/ServiceRegistry (E) + AutoServiceEntry/AutoServiceRegistry (E2)
  → SharedComponent, ProviderAllowlist, ServiceKey
  → Scopes: @EncScope, @AuthScope, @StorScope, @AnaScope, @SynScope (solo javax.inject)
  (K reutiliza los mismos FeatureProvider que H — sin contratos adicionales)
```

**Limitacion conocida:** los `*FeatureId` markers viven cada uno en su feature-impl, asi que
no hay acoplamiento transitivo entre features a traves de `di-contracts`. El unico riesgo es
que un feature-impl dependa de un `feature-*-api` ajeno solo para una cross-dep; eso es
explicito y deseado (R3/R4).

### Por que SdkConfig vive en sdk/api

`SdkConfig` es infraestructura compartida por todas las features. Vive en `sdk/api`
(umbrella). `di-contracts` NO lo importa: en init, el wiring lo inyecta como un
`SyntheticFeatureProvider` (Resolver) o lo pasa por la lambda `build` de un entry
(ServiceRegistry/AutoServiceRegistry), de modo que `di-contracts` permanece 100% neutro.
`SdkLogger` vive en `observability-api/`.

```
sdk/api/                       → SdkConfig + StorageBackend + MultiModuleSdkApi + re-exports feature-apis
observability-api/             → SdkLogger (interface)
feature-observability-impl/    → AndroidSdkLogger (impl, persistent)
sdk/di-contracts/              → NEUTRO: contratos + registries + scopes (cero imports de api/feature-api)
```

### Aislamiento de feature-impl

Los feature-impl no dependen de `impl-common-d-c` (que solo se usa en patrones monoliticos).
Cada feature-impl depende directamente de los feature-*-api especificos que necesita y de
`di-contracts` para la infraestructura (FeatureProvider/Resolver/registries) + scopes. Esto
garantiza aislamiento real:

```
feature-auth-impl → di-contracts (FeatureProvider, Flavor, Resolver, @AuthScope)
                   → feature-auth-api (AuthApi) + AuthFeatureId (marker propio)
                   → feature-enc-api (EncryptionApi, cross-feature dep)
                   → observability-api (SdkLogger)
                   → sdk/api (SdkConfig)
```

### Insight clave: aislamiento a nivel de contratos

A nivel de contratos DI, el grafo de dependencias se expresa sobre `*Api` interfaces (los
contratos publicos de cada `feature-*-api`). Cada provider/entry pide sus cross-deps con
`resolver.get(EncryptionApi::class.java)` (Resolver) o `registry.get(EncryptionApi::class.java)`
(registries); el `DaggerXxxComponent` interno de cada feature las recibe via `@BindsInstance`,
de modo que el compilador Dagger valida cada Component contra esos `*Api` en compilacion.

---

## Conclusion

Para la arquitectura **api / impl / integration** con visibilidad estricta:

1. **Los 17 patrones multi-modulo se organizan en 3 categorias:**
   - **Android-only (D, E2, G, H, H2, I, K, Q, Q2):** dependen de APIs JVM/Android (Dagger, ServiceLoader, PackageManager).
   - **KMP-compatible (N, O, O2, P, P2):** funcionan en todos los targets KMP (JVM, iOS, macOS, WASM). Usan sweet-spi o Koin nativo.
   - **Partial KMP (J, L, M):** el framework DI es KMP, pero el discovery usa ServiceLoader (JVM-only). Convertirlos a Full KMP es trivial (reemplazar ServiceLoader por sweet-spi).

2. **Los approaches que mejor escalan** sin comprometer los requisitos son: Koin, E2, H, H2, I, J, K, L, N, O, O2, P y P2.
   - **Koin (monolitico):** si el equipo acepta resolucion runtime (mitigable con `checkModules()` en tests).
   - **E2:** si compile-time safety es requisito duro (Dagger valida cada Component).
   - **H:** si zero edicion central es prioritario y se acepta ~79x overhead en init vs G (imperceptible en produccion: < 1 ms).
   - **I:** si se quiere eliminar toda dependencia de framework DI (zero codegen, zero anotaciones).
   - **J:** si se necesita compile-time safety + KMP support (kotlin-inject via KSP).
   - **K:** si se prefiere manifest metadata sobre ServiceLoader (Firebase-style, Android-only).
   - **L, N:** Koin + auto-discovery (ServiceLoader o sweet-spi). N es Full KMP.
   - **O, O2, P, P2:** Koin DSL o Koin Annotations, Full KMP, zero ServiceLoader.

3. **D y G son sólidos hasta ~30 features.**
   G es D con factory functions (Components `internal`). En ambos, el wiring manual
   en el facade es el cuello de botella a escala.

4. **E mejora sobre D/G** eliminando `when` blocks, pero el Feature enum expuesto
   al consumidor y su crecimiento lineal lo limitan.

5. **Q y Q2 (Hilt-style)** ofrecen compile-time safety completa via @Component monolitico,
   pero no tienen lean binary ni escalabilidad a 50+ features (= A con modules per-feature).

6. **B y C son para features independientes.** Si las features tienen cross-deps
   significativas, estos approaches no escalan.

7. **A no es adecuado** para esta arquitectura — la separación Gradle pierde sentido
   si todo se compila en un `@Component` monolítico.

8. **Hybrid** es la respuesta cuando el SDK es KMP pero la app consumidora es Dagger.

9. **Las `*Api` interfaces (en cada `feature-*-api`) son el enabler** para D, E, E2, G, H, H2, I, J, K, L, M, N, O, O2, P, P2, Q y Q2 en multi-módulo.
   Sin ellas, los features dependerían de `@Component` classes (implementaciones)
   de otros features — violando la regla de "features solo conocen apis".
   Cada feature pide sus cross-deps como `*Api` (`resolver.get(EncryptionApi::class.java)`) y su
   `DaggerXxxComponent` interno las recibe via `@BindsInstance`. Los registries keyed-by-feature
   (E/E2) identifican cada feature con un `*FeatureId` marker neutro, no con una interfaz tipada.
   G lleva esto un paso más allá: los Components son `internal` y solo se exponen
   factory functions que retornan `*Api` (o un Bundle local para multi-servicio).
   H lleva esto un paso más allá que G: el wiring module es inmutable y resuelve
   dependencias vía DFS, eliminando la necesidad de `ensure*()` manuales.
   H2 es el hermano lazy-factory de H — mismo discovery y mismos providers, pero el
   Resolver corre en modo `lazyServices` (factory `() -> T` por servicio, sin memoizar;
   la identidad del singleton la posee el `@Scope` de Dagger). Ventaja condicional
   (~4,2x si difiere servicios caros de un provider multi-servicio consumido parcialmente;
   ~+5% mas lento en el grafo real del demo). Ver `docs/pattern-h2-benchmark-report.md`.
   K reutiliza los mismos FeatureProviders que H pero con manifest metadata como
   mecanismo de discovery en vez de ServiceLoader.
   I y J usan el mismo Resolver y mecanismo DFS que H, pero con un `Flavor` distinto en el
   mismo `FeatureProvider` (el wiring filtra por flavor en ServiceLoader):
   I (`Flavor.PURE`) elimina completamente el framework DI — inyección directa por constructor.
   J (`Flavor.KI`) usa kotlin-inject Components generados por KSP.
   Ver implementación real en `feature-*-impl/` (providers con flavor + `*Api`) + `sdk/di-contracts/` (infra neutra).

**No hay approach universalmente mejor.** La elección depende de: tamaño del SDK,
cantidad de cross-deps, requisito de KMP, compile-time safety, y equipo disponible
para mantener el wiring.
