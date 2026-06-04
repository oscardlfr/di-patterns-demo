# Patrones Multi-Modulo Android-Only (D, E2, G, H, H2, I, K, Q, Q2)

Los 9 patrones Android-only comparten una restriccion: dependen de APIs que solo
existen en JVM/Android (Dagger genera Java, `ServiceLoader` usa `META-INF/services/`,
`PackageManager` es Android-only). No compilan para iOS, macOS ni WASM.

Todos implementan la misma interfaz `MultiModuleSdkApi` y comparten el contrato
neutro `FeatureProvider` (flavor-tagged) definido en `di-contracts/`. Tras el
refactor, `di-contracts` no importa ningun tipo de `sdk/api` ni de feature-apis
— cada feature-impl define sus Bundles locales privados cuando expone
multi-servicio desde un mismo Component (ver `docs/shared/cross-feature-deps.md`).

**Abstraccion runtime-flexible (Req 12)**: H, H2, I, K cumplen. Son los unicos de
este grupo que declaran las feature-impls como `runtimeOnly(...)`, permitiendo
BYOF (la app consumidora puede elegir versiones de feature-impl). Los demas
(D, E2, G, Q, Q2) usan `implementation(feature-impl)` — no son distribuibles
independientemente.

Para la documentacion completa con codigo de D, E2, G, H, I y K, ver
`docs/multimodule/patterns-overview.md`. Este documento contiene un resumen
de esos 6 patrones (mas H2, el hermano lazy-factory de H) mas la documentacion
completa de Q y Q2. El detalle de benchmarks de H2 vive en
`docs/pattern-h2-benchmark-report.md`.

---

## 1. Resumen de Patrones Existentes

### Pattern D -- Component Dependencies (sdk-wiring)

Conceptualmente, D ilustra la técnica Dagger de *component-dependencies* (un
`@Component` que declara `dependencies=[contrato]`). El baseline real (`MultiModuleSdk`)
la implementa pragmáticamente: funciones factory que encapsulan un `DaggerComponent`
interno + campos cacheados + `when`-dispatch en el facade. Lazy init real: cada
servicio se crea on-demand via `ensure*()` con cascada de dependencias.

- **Discovery:** Manual (when-block en el facade)
- **Escala:** No escala a 50+ (`ensure*()` crece por feature Y `when` del facade crece por API -- mismo problema de facade que O/O2/P/P2/Q/Q2)
- **Init Cold:** 1,212 ns

### Pattern E2 -- Auto-Init Registry (wiring-e2)

Un `AutoServiceRegistry` cataloga `AutoServiceEntry` en init (HashMap puts)
y construye Components on-demand via DFS recursivo en `get<T>()`. El facade es
casi inmutable: anadir modulo = 1 linea en `allEntries()`.

- **Discovery:** Auto (Registry DFS)
- **Escala:** Si (1 linea por feature)
- **Init Cold:** 7,665 ns

### Pattern G -- Factory Functions (wiring-g)

Identico a D, pero cada feature-impl expone una funcion factory publica
(`buildXxxBundle(deps)` / `buildXxxService(deps)`) que encapsula la creacion del
`DaggerComponent`. El Component queda `internal`. Mismo patron lazy `ensure*()`.

- **Discovery:** Manual (factory functions)
- **Escala:** No escala a 50+ (`ensure*()` crece por feature Y `when` del facade crece por API -- mismo problema de facade que O/O2/P/P2/Q/Q2)
- **Init Cold:** 1,257 ns

### Pattern H -- ServiceLoader + FeatureProvider + Resolver DFS (wiring-h)

Cada feature-impl declara un `FeatureProvider` (~8 lineas). Las dependencias son
implicitas: lo que el provider pide al `Resolver` dentro de `build()` se construye
via DFS recursivo. El wiring module descubre providers via `ServiceLoader` y es
completamente inmutable. Los ciclos se detectan en el primer `get()` via el set
`buildingProviders` y se reportan como `CircularDependencyException`
(detalles en [docs/shared/exception-hierarchy.md](../../shared/exception-hierarchy.md)).

- **Discovery:** ServiceLoader
- **Escala:** Si (zero edicion del wiring)
- **Init Cold:** 104,591 ns

### Pattern H2 -- H Lazy-Factory (wiring-h2)

Hermano lazy-factory de H: mismo discovery (`ServiceLoader` filtrado por `Flavor.DAGGER`)
y los mismos providers Dagger que H. La unica diferencia es que el `Resolver` corre en
modo `lazyServices`: cada provider registra **una factory por servicio**
(`{ component.encryption() }`, `{ component.hash() }`) en vez de un `Map` ya materializado,
y el Resolver **no memoiza** — despacha la factory en cada `get()`. La identidad del
singleton la posee el `@Scope` de Dagger (p.ej. `@EncScope` DoubleCheck), no el Resolver,
lo que da laziness **por-servicio**: pedir `Encryption` no construye `Hash`.

La ventaja es **condicional**: ~4,2x mas rapido solo cuando un provider multi-servicio con
servicios caros se consume parcialmente (deferir lo que no se usa). En el grafo real del
demo es ~+5% mas lento (el unico servicio diferible, `Hash`, es trivial y el dispatch lazy
cuesta mas que construirlo), y H es mas simple. Detalle en
[../../pattern-h2-benchmark-report.md](../../pattern-h2-benchmark-report.md).

- **Discovery:** ServiceLoader (identico a H)
- **Escala:** Si (zero edicion del wiring, hereda de H)
- **Init Cold:** ~ H (mismo discovery); ventaja condicional ~4,2x / ~+5% segun consumo

### Pattern I -- Pure (zero DI framework) (wiring-i)

Misma arquitectura que H (ServiceLoader + Resolver DFS), pero las features se
construyen sin ningun framework DI. Cada provider es un `FeatureProvider` con
`Flavor.PURE` que crea servicios directamente via constructores Kotlin.

- **Discovery:** ServiceLoader
- **Escala:** Si (zero edicion del wiring)
- **Init Cold:** 109,328 ns

### Pattern K -- AndroidManifest Metadata Discovery (wiring-k)

Misma arquitectura que H, pero el discovery usa `PackageManager.getServiceInfo()`
para leer `<meta-data>` del AndroidManifest.xml mergeado. Requiere Android Context.
Es el mas lento en init por el overhead de PackageManager + reflexion.

- **Discovery:** AndroidManifest meta-data
- **Escala:** Si (zero edicion del wiring)
- **Init Cold:** 250,403 ns

---

## 2. Pattern Q -- Hilt-style Dagger (wiring-q)

### Concepto

Cada feature-impl define un `@Module @InstallIn(SingletonComponent)` siguiendo
las convenciones de Hilt. En una app Hilt real, estos modules se auto-descubren
via `@HiltAndroidApp`. Aqui se incluyen explicitamente en un `@Component` para
benchmarkear Dagger compile-time DI sin requerir el lifecycle de Hilt Application.

Clave: el wiring NO tiene when-blocks ni Resolver. El `@Component` de Dagger
ya conoce todos los modules en compilacion. El facade solo crea el component y
expone los bindings.

### Codigo del wiring

```kotlin
// sdk/wiring-q/src/main/kotlin/.../MultiModuleSdkQ.kt

@Singleton
@Component(
    modules = [
        HiltEncModule::class,
        HiltAuthModule::class,
        HiltStorModule::class,
        HiltAnaModule::class,
        HiltSynModule::class,
    ],
)
interface SdkComponent {
    fun context(): Context
    fun encryption(): EncryptionApi
    fun hash(): HashApi
    fun auth(): AuthApi
    fun storage(): StorageApi
    fun analytics(): AnalyticsApi
    fun sync(): SyncApi

    @Component.Factory
    interface Factory {
        fun create(
            @BindsInstance context: Context,
            @BindsInstance config: SdkConfig,
            @BindsInstance logger: SdkLogger,
            @BindsInstance storageBackend: StorageBackend,
        ): SdkComponent
    }
}

object MultiModuleSdkQ : MultiModuleSdkApi {

    private var _component: SdkComponent? = null
    private var _initialized = false
    private var _logger: SdkLogger = buildLogger()

    override val isInitialized: Boolean get() = _initialized
    override val builtFeatureCount: Int get() = if (_initialized) 5 else 0

    override fun init(context: Context, config: SdkConfig) {
        check(!_initialized) { "MultiModuleSdkQ already initialized." }
        _component = DaggerSdkComponent.factory().create(
            context = context.applicationContext,
            config = config,
            logger = _logger,
            storageBackend = config.storageBackend,
        )
        _initialized = true
    }

    override fun <T : Any> get(clazz: Class<T>): T {
        check(_initialized) { "MultiModuleSdkQ not initialized." }
        val component = _component ?: error("component is null")
        return when (clazz) {
            EncryptionApi::class.java -> component.encryption()
            HashApi::class.java -> component.hash()
            AuthApi::class.java -> component.auth()
            StorageApi::class.java -> component.storage()
            AnalyticsApi::class.java -> component.analytics()
            SyncApi::class.java -> component.sync()
            SdkLogger::class.java -> _logger
            Context::class.java -> component.context()
            else -> error("No binding for ${clazz.simpleName}")
        } as T
    }

    override fun shutdown() {
        if (!_initialized) return
        _component = null
        _initialized = false
    }
}
```

### Diferencia clave con D/G

En D y G, el facade orquesta la creacion de Components individuales con `ensure*()`
y gestiona el orden de dependencias manualmente. En Q, Dagger resuelve TODO el
grafo en compilacion: el facade solo llama `DaggerSdkComponent.factory().create()`
y los bindings ya estan conectados.

En D, anadir una feature requiere editar when-blocks. En Q, anadir una feature
requiere anadir un `@Module` a la lista del `@Component` (1 linea) **mas** anadir 1 rama
al `when (clazz)` del `MultiModuleSdkQ.get<T>(Class)` por cada API expuesta. **Coste real
por feature: 1 linea + N ramas (1 por API).**

### Ventajas

- **Compile-time safe.** Todo el grafo se valida en compilacion. Module faltante = error KSP.
- **Hilt-familiar.** Sigue las convenciones `@Module @InstallIn()` que los desarrolladores Android conocen.
- **Init ultra-rapido.** 676 ns -- segundo mas rapido despues de Metro (603 ns).
- **Zero Resolver.** Sin DFS, sin ServiceLoader, sin Registry. Dagger genera el wiring.
- **Shutdown trivial.** Basta con nullificar el component.

### Desventajas

- **Modules explicitos** (Req 6 fail): cada feature @Module se lista en el @Component
  (1 linea por feature). Edicion central.
- **Facade no inmutable** (Req 11 fail): el dispatcher `MultiModuleSdkQ.get<T>(Class)`
  mantiene un `when (clazz)` que crece 1 rama por API. A 50 features × 10 APIs = 500
  ramas mantenidas a mano. Mitigable con KSP propio.
- **Doble crecimiento**: feature nueva = 1 linea en `@Component(modules=[...])` MAS N
  ramas en `when` del facade. Pattern D solo tenia el segundo, no el primero.
- **JVM exclusivo.** Dagger no soporta KMP.
- **No es Hilt real.** Sin @HiltAndroidApp, los modules no se auto-descubren.
- **Eager por defecto.** Todos los @Singleton se crean al construir el component.

---

## 3. Pattern Q2 -- Hilt-style Dagger Lazy (wiring-q2)

### Concepto

Identico a Q pero los metodos de provision del component retornan `dagger.Lazy<T>`
en vez de `T` directo. El component se crea en `init()`, pero los `@Singleton`
NO se instancian hasta el primer acceso via `Lazy.get()`. Un `LazyCreationTracker`
cuenta cuantas features se han materializado.

### Codigo del wiring

```kotlin
// sdk/wiring-q2/src/main/kotlin/.../MultiModuleSdkQ2.kt

@Singleton
@Component(
    modules = [
        HiltEncModule::class,
        HiltAuthModule::class,
        HiltStorModule::class,
        HiltAnaModule::class,
        HiltSynModule::class,
    ],
)
interface SdkComponent {
    fun context(): Context
    fun encryption(): dagger.Lazy<EncryptionApi>
    fun hash(): dagger.Lazy<HashApi>
    fun auth(): dagger.Lazy<AuthApi>
    fun storage(): dagger.Lazy<StorageApi>
    fun analytics(): dagger.Lazy<AnalyticsApi>
    fun sync(): dagger.Lazy<SyncApi>

    @Component.Factory
    interface Factory {
        fun create(
            @BindsInstance context: Context,
            @BindsInstance config: SdkConfig,
            @BindsInstance logger: SdkLogger,
            @BindsInstance storageBackend: StorageBackend,
        ): SdkComponent
    }
}

object MultiModuleSdkQ2 : MultiModuleSdkApi {

    private var _component: SdkComponent? = null
    private var _initialized = false
    private var _tracker: LazyCreationTracker.Instance? = null
    private var _logger: SdkLogger = buildLogger()

    override val isInitialized: Boolean get() = _initialized
    override val builtFeatureCount: Int get() = _tracker?.count ?: 0

    override fun init(context: Context, config: SdkConfig) {
        check(!_initialized) { "MultiModuleSdkQ2 already initialized." }
        _tracker = LazyCreationTracker.activate()
        _component = DaggerSdkComponent.factory().create(
            context = context.applicationContext,
            config = config,
            logger = _logger,
            storageBackend = config.storageBackend,
        )
        _initialized = true
    }

    override fun <T : Any> get(clazz: Class<T>): T {
        check(_initialized) { "MultiModuleSdkQ2 not initialized." }
        val component = _component ?: error("component is null")
        return when (clazz) {
            EncryptionApi::class.java -> component.encryption().get()
            HashApi::class.java -> component.hash().get()
            AuthApi::class.java -> component.auth().get()
            // ...demas bindings con .get()
            else -> error("No binding for ${clazz.simpleName}")
        } as T
    }

    override fun shutdown() {
        if (!_initialized) return
        LazyCreationTracker.deactivate()
        _component = null
        _tracker?.clear()
        _tracker = null
        _initialized = false
    }
}
```

### Diferencia clave con Q

En Q, `component.encryption()` retorna `EncryptionApi` directamente -- el singleton
ya esta instanciado. En Q2, `component.encryption()` retorna `dagger.Lazy<EncryptionApi>`
y el singleton se crea la primera vez que se llama `.get()`.

Impacto en benchmarks:
- **Init Cold:** Q = 676 ns, Q2 = 1,080 ns (el Lazy wrapper anade ~400 ns)
- **Re-Init:** Q = 1,939 ns, Q2 = 2,866 ns (Q lidera tras el refactor del logger; ambos en el mismo orden de magnitud)
- **Lazy noDeps:** Q = 1,735 ns, Q2 = 236 ns (6.5x -- singleton bajo demanda)

### Ventajas

- **Re-init ultra-rapido.** 2,866 ns -- en el mismo rango que Q (1,939 ns) tras el refactor del logger singleton; ambos viables para hot restart.
- **Lazy real.** Singletons se crean solo cuando se usan. Si solo accedes 2 de 5 features,
  las otras 3 nunca se instancian.
- **Mismo compile-time safety que Q.** Todo validado por Dagger en compilacion.
- **LazyCreationTracker.** Observabilidad: puedes saber cuantas features se han materializado.

### Desventajas

- **Init ligeramente mas lento.** 1,080 ns vs 676 ns (+60%) por el setup de LazyCreationTracker.
- **JVM exclusivo.** Dagger no soporta KMP.
- **dagger.Lazy wrapper.** Cada acceso paga el coste de `.get()` (trivial despues de la primera vez).

---

## 4. Tabla Comparativa Android-Only

### Caracteristicas

| Criterio | D<br>*(Dagger when-block)* | E2<br>*(Registry DFS)* | G<br>*(Factory functions)* | H<br>*(Resolver+Dagger)* | H2<br>*(Resolver lazy-factory)* | I<br>*(Pure Resolver)* | K<br>*(Manifest Discovery)* | Q<br>*(Dagger @Module)* | Q2<br>*(Dagger Lazy)* |
|----------|---|---|----|---|---|---|---|---|---|
| **Framework DI** | Dagger | Dagger | Dagger | Dagger + SL | Dagger + SL | Ninguno | Dagger + Manifest | Dagger | Dagger |
| **Wiring grafo (Req 6)** | No | ~ | No | Si | Si | Si | Si | No | No |
| **Wiring facade (Req 11)** | No | Si | No | Si | Si | Si | Si | No | No |
| **Auto-descubrimiento** | No | No | No | ServiceLoader | ServiceLoader | ServiceLoader | Manifest | Compile-time | Compile-time |
| **Escala 50+** | No (ambos ejes) | ~ (1 linea/feat) | No (ambos ejes) | Si | Si | Si | Si | ~ (grafo + facade manuales, mitigable KSP) | ~ (grafo + facade manuales, mitigable KSP) |
| **Compile-time safe** | Completo | Completo | Completo | Per-Component | Per-Component | No | Per-Component | Completo | Completo |
| **Lazy singletons** | Si (ensure) | Si (DFS) | Si (ensure) | Si (DFS) | Si (por-servicio; singleton via @Scope) | Si (DFS) | Si (DFS) | No | Si (dagger.Lazy) |
| **Codegen** | KSP -> Java | KSP -> Java | KSP -> Java | KSP -> Java | KSP -> Java | Ninguno | KSP -> Java | KSP -> Java | KSP -> Java |

### Benchmarks resumen (Samsung Galaxy S22 Ultra)

| Operacion | D<br>*(Dagger when-block)* | E2<br>*(Registry DFS)* | G<br>*(Factory functions)* | H<br>*(Resolver+Dagger)* | I<br>*(Pure Resolver)* | K<br>*(Manifest Discovery)* | Q<br>*(Dagger @Module)* | Q2<br>*(Dagger Lazy)* |
|-----------|---:|---:|---:|---:|---:|---:|---:|---:|
| Init Cold (ns) | 1,456 | 7,665 | 1,524 | 104,591 | 109,328 | 250,403 | 1,112 | 1,307 |
| Resolve First (ns) | 14 | 41 | 14 | 41 | 41 | 41 | 13 | 63 |
| Lazy noDeps (ns) | 411 | 1,380 | 392 | 1,745 | 2,816 | 3,872 | 215 | 394 |
| Lazy cascade (ns) | 840 | 5,171 | 1,051 | 6,829 | 3,370 | 5,672 | 455 | 796 |
| Re-Init (ns) | 4,636 | 16,136 | 4,620 | 291,735 | 270,261 | 496,327 | 1,939 | 2,866 |

> **H2** comparte la ruta de discovery de H (ServiceLoader + Dagger), por lo que su init/re-init
> son ~ los de H. Su diferencia es de resolve por-servicio y solo se mide en escenarios dedicados:
> ~4,2x mas rapido en consumo parcial de un provider multi-servicio caro, ~+5% mas lento en el
> grafo real del demo. Cifras y metodologia en [../../pattern-h2-benchmark-report.md](../../pattern-h2-benchmark-report.md).

### Ranking Init Cold

1. **Q** (676 ns) -- Dagger compile-time, todo pre-wired
2. **Q2** (1,080 ns) -- Dagger Lazy, setup de tracker anade ~400 ns
3. **D** (1,212 ns) -- Solo construye CoreComponent en init
4. **G** (1,257 ns) -- Identico a D con factory functions
5. **E2** (7,665 ns) -- Catalogar entries en HashMaps
6. **H** (104,591 ns) -- ServiceLoader + Dagger
7. **I** (109,328 ns) -- ServiceLoader sin framework DI
8. **K** (250,403 ns) -- PackageManager + reflexion

(H2 no se lista por separado: comparte la ruta de init de H. Ver nota arriba.)

---

## 5. Cuando Elegir Cada Patron

| Situacion | Patron | Razon |
|-----------|--------|-------|
| App con Hilt existente | **Q** | Convenciones familiares, init rapido |
| SDK con hot restart frecuente | **Q2** | Re-init 11.6x mas rapido que Q |
| Proyecto pequeno (<10 features) | **D** o **G** | Simple, compile-time safe, sin overhead |
| SDK con plugins dinamicos | **H** | Auto-discovery, wiring inmutable |
| Provider multi-servicio caro consumido en parte | **H2** | Lazy por-servicio (singleton via @Scope); ~4,2x solo si se difieren servicios caros |
| Sin dependencia en frameworks | **I** | Zero DI, zero KSP, maximo control |
| Firebase-style init | **K** | AndroidManifest discovery |
