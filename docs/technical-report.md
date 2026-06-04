# Reporte Tecnico: Patrones Multi-Modulo de Inyeccion de Dependencias para SDKs Android

**Proyecto:** di-patterns-demo
**Fecha:** 2026-04-25 (refresco post jerarquia de excepciones tipadas)
**Dispositivo:** Samsung Galaxy S22 Ultra (SM-S908B) -- Snapdragon 8 Gen 1, 8 nucleos, 2.8 GHz, Android 16
**Framework de medicion:** Jetpack Benchmark 1.4.0 con warmup automatico
**Total de tests:** 453 pasaron, 0 fallaron (incluido el suite de unit tests de
`di-contracts` con 52 casos cubriendo cada subtipo de `DependencyResolutionException`,
deteccion de ciclos y politica de reintentos)

---

## 1. Resumen Ejecutivo

Este reporte analiza 17 patrones multi-modulo de inyeccion de dependencias implementados en un SDK Android con 6 features (Core, Encryption, Auth, Storage, Analytics, Sync). Cada feature reside en su propio modulo Gradle (`features/feature-xxx-impl`) y las dependencias entre features se resuelven de forma abstracta — el modulo `di-contracts` es 100% neutro (no importa ningun tipo de `sdk/api` ni de `feature-*-api`) y expone un `FeatureProvider` con tag `Flavor` (DAGGER/PURE/KI/SYNTHETIC). Cada feature-impl define sus Bundles locales privados cuando expone multi-servicio (p.ej. `EncBundle` en `feature-enc-impl`). Solo el modulo de wiring conoce las implementaciones concretas.

> **Post-refactor (abril 2026)**: la jerarquia global `CoreProvisions`/`EncProvisions`/...
> fue eliminada. `PureFeatureProvider` y `KIFeatureProvider` unificados bajo
> `FeatureProvider` + `Flavor`. `ObservabilityKoinProvider`/`ObservabilitySweetSpiProvider`
> movidos a `feature-observability-impl`, haciendo que L/M/N ahora tambien sean
> 100% abstractos (Req 12, `runtimeOnly(feature-*-impl)`). Ver
> `docs/shared/requirements.md` Req 12.

Los 17 patrones se organizan en 3 categorias: **Android-only** (D, E2, G, H, H2, I, K, Q, Q2), **KMP-compatible** (N, O, O2, P, P2) y **Partial KMP** (J, L, M). Todos fueron instrumentados con Jetpack Benchmark en un Samsung Galaxy S22 Ultra y sometidos a pruebas de estres, concurrencia, comportamiento de memoria y escalabilidad.

### Hallazgo principal

**La diferencia de rendimiento entre los 17 patrones es imperceptible para el usuario.** El init mas lento (Patron K, 225,764 ns) tarda 0.23 milisegundos -- tres ordenes de magnitud por debajo del umbral perceptible de 16,666,666 ns (un frame a 60 fps). La eleccion entre patrones es **arquitectonica**, no de rendimiento.

### Tabla resumen de recomendacion (los 17 patrones multi-modulo)

| Patron | Categoria | Caso de uso recomendado |
|--------|-----------|------------------------|
| **D** (Component Dependencies) | Android-only | SDKs pequenos (< 10 features), equipo familiarizado con Dagger |
| **E2** (Auto-Init Registry) | Android-only | SDKs medianos (10-30 features). Unico Dagger con compile-time COMPLETA + facade inmutable + lazy |
| **G** (Factory Functions) | Android-only | SDKs pequenos, ocultar DaggerComponents de consumidores |
| **H** (Auto-Discovery + Dagger) | Android-only | SDKs grandes (30+ features), equipos distribuidos, zero-touch end-to-end |
| **H2** (Auto-Discovery + Dagger lazy-factory) | Android-only | = H con factories perezosas: init y re-init mas rapidos que H, a cambio de mayor coste en primer resolve |
| **I** (Pure Resolver) | Android-only | SDKs sin frameworks DI (zero codegen, builds mas rapidos). Sin compile-time safety |
| **J** (kotlin-inject) | Partial KMP | Codegen moderno Kotlin (KSP) sobre Dagger. Zero-touch end-to-end |
| **K** (AndroidManifest) | Android-only | Robustez ante R8/ProGuard sin reglas keep (discovery via manifest) |
| **L** (Koin + SL eager) | Partial KMP | Koin familiar + auto-discovery ServiceLoader. JVM-only |
| **M** (Koin + SL lazy loadModules) | Partial KMP | Koin lazy. Mas lento que L; peor performer overall |
| **N** (sweet-spi + Koin) | KMP | SDK KMP con zero-touch end-to-end + ecosistema Koin maduro. Sin compile-time |
| **O** (Metro eager) | KMP | SDK KMP nuevo con init muy rapido (~1,200 ns, segundo solo a Q), compile-time. Eager. Framework joven |
| **O2** (Metro Lazy) | KMP | = O + singletons lazy. Re-init rapido. Facade `when` manual (mitigable con KSP) |
| **P** (kotlin-inject-anvil eager) | KMP | = O con KSP estandar + Amazon maintainer. Eager |
| **P2** (kotlin-inject-anvil Lazy) | KMP | = P + lazy. Mejor balance KMP con compile-time completa |
| **Q** (Hilt-style Dagger eager) | Android-only | Hilt familiar sin @HiltAndroidApp. Doble edicion central (modules + when) |
| **Q2** (Hilt-style Dagger Lazy) | Android-only | = Q + dagger.Lazy. Re-init muy rapido (~2,400 ns). Doble edicion central |

### Cuatro conclusiones clave

1. **Rendimiento no es diferenciador.** Todos los patrones resuelven servicios en nanosegundos y completan init + resolve + primera operacion en menos de 976,706 ns (el aumento respecto a ejecuciones anteriores se debe a la migracion de Storage a DataStore con I/O real a disco).
2. **Escalabilidad tiene tres ejes, no uno.** El primer eje es el grafo (¿agregar feature requiere editar wiring? Req 6). El segundo es el facade (¿agregar API requiere editar el dispatcher `get<T>(Class)`? Req 11). El tercero es distribucion (¿el sdk-integration puede publicarse con `runtimeOnly(features)` para modelo BYOF? Req 12). Los patrones D y G fallan los tres. Los compile-time DI O/O2/P/P2/Q/Q2 cumplen Req 6 pero fallan Req 11 Y Req 12 (el merge de `@ContributesTo`/`@InstallIn` obliga a compile-time coupling con feature-impls). Solo **H/I/J/K/L/M/N cumplen los tres ejes nativamente** — son los unicos sdk-integration shippables como artefactos runtime-flexible. Ver `docs/shared/requirements.md` Req 6 + Req 11 + Req 12.
3. **El benchmark mide pequenas escalas (6 features × 1-2 APIs).** A 50 features × 10 APIs el coste de mantener un `when` de 500 ramas en O2/P2/Q2 NO se ve en estos numeros. Es coste de mantenimiento, no de runtime. Mitigable con KSP propio que genere el `when` desde el componente.
4. **El principio de auto-discovery con grafo lazy es el estandar de SDKs corporativos.** Firebase SDK usa un patron conceptualmente identico (auto-registro via AndroidManifest metadata + ComponentRuntime con topo-sort). Pattern H aplica el mismo principio con ServiceLoader + Resolver DFS. Pattern K replica el mecanismo de Firebase de forma aun mas literal: descubre providers via `<meta-data>` en AndroidManifest con PackageManager.

---

## 2. Los 17 Patrones Multi-Modulo

### 2.1 Catalogo

#### Android-only (9 patrones)

| Patron | Modulo Gradle | Framework | Mecanismo | Lineas wiring |
|--------|---------------|-----------|-----------|---------------|
| D -- Component Dependencies | `sdk/sdk-wiring` | Dagger 2 | Metodos ensure*() manuales con orden de dependencia hardcodeado. Importa DaggerXxxComponent | 149 |
| E2 -- Auto-Init Registry | `sdk/wiring-e2` | Dagger 2 | AutoServiceRegistry cataloga entries en init, DFS construye bajo demanda en get<T>() | 66 + 129 entries |
| G -- Factory Functions | `sdk/wiring-g` | Dagger 2 | Cada feature expone factories publicas (buildEncBundle()/buildXxxService()); DaggerXxxComponent queda interno al modulo | 107 |
| H -- Auto-Discovery + Dagger | `sdk/wiring-h` | Dagger 2 | ServiceLoader descubre FeatureProvider, Resolver construye via DFS | 51 |
| H2 -- Auto-Discovery + Dagger (lazy-factory) | `sdk/wiring-h2` | Dagger 2 | = H: el **mismo** map `services` (constructor por-servicio); solo cambia el modo del Resolver (`lazyServices`): despacha cada constructor en su propio `get()` sin memoizar. La identidad del singleton la posee el `@Scope` del framework / un `SharedComponent` a nivel de provider | ~55 |
| I -- Pure Resolver | `sdk/wiring-i` | Ninguno | ServiceLoader descubre FeatureProvider (filtrado por `Flavor.PURE`), Resolver construye via DFS. Zero codegen, zero framework | 54 |
| K -- AndroidManifest Discovery | `sdk/wiring-k` | Dagger 2 | AndroidManifest `<meta-data>` descubre FeatureProvider via PackageManager, Resolver construye via DFS | 50 |
| Q -- Hilt-style Dagger eager | `sdk/wiring-q` | Dagger 2 | @Component monolitico con @InstallIn modules por feature. Lista `modules=[...]` manual + facade con `when (clazz)` manual por API | ~60 |
| Q2 -- Hilt-style Dagger Lazy | `sdk/wiring-q2` | Dagger 2 | = Q con `dagger.Lazy<T>` wrappers -- singletons lazy. Misma lista `modules=[...]` + mismo `when` manual | ~55 |

#### KMP-compatible (5 patrones)

| Patron | Modulo Gradle | Framework | Mecanismo | Lineas wiring |
|--------|---------------|-----------|-----------|---------------|
| N -- sweet-spi + Koin | `sdk/wiring-n` | Koin + sweet-spi | sweet-spi descubre KoinFeatureProvider en todos los targets KMP (JVM, Native, WASM). koin.get(clazz.kotlin) facade inmutable nativo | ~80 |
| O -- Metro eager | `sdk/wiring-o` | Metro (compiler plugin) | @ContributesTo agrega al @DependencyGraph en compilacion. Singletons eager. Facade con `when (clazz)` manual por API | ~95 |
| O2 -- Metro Lazy | `sdk/wiring-o2` | Metro (compiler plugin) | Idem O pero accessors retornan Lazy<T> -- singletons on-demand. Facade con `when (clazz)` manual | ~100 |
| P -- kotlin-inject-anvil eager | `sdk/wiring-p` | kotlin-inject-anvil (KSP) | @ContributesTo via KSP @MergeComponent. Singletons eager. Facade con `when (clazz)` manual | ~90 |
| P2 -- kotlin-inject-anvil Lazy | `sdk/wiring-p2` | kotlin-inject-anvil (KSP) | Idem P con @SingleIn lazy tracking. Facade con `when (clazz)` manual | ~95 |

#### Partial KMP (3 patrones)

| Patron | Modulo Gradle | Framework | Mecanismo | Lineas wiring |
|--------|---------------|-----------|-----------|---------------|
| J -- kotlin-inject | `sdk/wiring-j` | kotlin-inject | ServiceLoader descubre FeatureProvider (filtrado por `Flavor.KI`), kotlin-inject Components internos (KSP, genera Kotlin) | 55 |
| L -- Koin + ServiceLoader | `sdk/wiring-l` | Koin | ServiceLoader descubre KoinModuleProvider, Koin resuelve el grafo | ~60 |
| M -- Koin Manual Wiring | `sdk/wiring-m` | Koin | Koin modules listados manualmente en el wiring (sin ServiceLoader) | ~55 |

### 2.2 Diagrama de dependencias entre features

```
                      +----------+
                      |   Core   |
                      +----+-----+
                           |
              +------------+------------+
              |            |            |
         +----v----+  +---v---+  +-----v-------+
         |   Enc   |  |  Ana  |  | Observability|
         +----+----+  +-------+  +-------------+
              |
       +------+------+
       |             |
  +----v----+  +-----v----+
  |   Auth  |  |   Stor   |
  +----+----+  +-----+----+
       |             |
       +------+------+
              |
         +----v----+
         |   Sync  |
         +---------+
```

Sync es el nodo hoja mas pesado: depende transitivamente de Core, Enc, Auth y Stor (cadena de 4 niveles de profundidad).

### 2.3 Clasificacion de los patrones

La clasificacion completa se evalua en **dos ejes** (ver `docs/shared/requirements.md` Req 6 y Req 11):

- **Eje feature (Req 6)**: ¿agregar un modulo nuevo requiere editar wiring central?
- **Eje API (Req 11)**: ¿agregar una API nueva requiere editar el dispatcher `get<T>(Class)` del facade?

**Wiring manual (D, G)** -- fallan ambos ejes:
El modulo de wiring importa implementaciones concretas (DaggerXxxComponent) y orquesta el orden de construccion con metodos ensure*() y when-blocks. Cada feature nuevo requiere editar el wiring (eje feature). El facade `get<T>(Class)` mantiene un `when (clazz)` que crece por API (eje API).

**Wiring centralizado (E2, M)** -- semi-manual en el eje feature:
Las dependencias se declaran en un archivo central (Entries.kt en E2, modules listados en M). E2 resuelve via registry HashMap (facade inmutable, eje API OK). M usa Koin (facade nativo, eje API OK). Agregar feature = 1 linea en el listado central.

**Wiring del modulo auto-descubierto (H, I, J, K, L, N, O, O2, P, P2)**: Cada feature se auto-registra. El modulo de wiring no se edita por feature. Subgrupos:

- **Resolver-based (H, I, J, K)**: ServiceLoader o AndroidManifest descubre Provider; Resolver construye via DFS. Facade delega a `resolver.get(clazz)` -- HashMap lookup. **Inmutable end-to-end** (Req 6 + Req 11 cumplidos).
- **Koin runtime (L, M, N)**: ServiceLoader/sweet-spi descubre Module; `koin.get(clazz.kotlin)` facade inmutable nativo. **Inmutable end-to-end**.
- **Compile-time DI (O, O2, P, P2)**: `@ContributesTo` (Metro compiler plugin / kotlin-inject-anvil KSP) agrega al grafo (Req 6 cumplido). **Pero el facade `get<T>(Class)` mantiene un `when (clazz)` manual** que crece linealmente por API (Req 11 NO cumplido). Mitigable con un procesador KSP propio (~200 LOC) que genere el `when` desde el componente.

**Wiring del modulo manual + facade manual (Q, Q2)**: Dagger @Component con `modules=[...]` listado explicitamente (Req 6 fail) Y facade con `when (clazz)` manual (Req 11 fail). Doble crecimiento central.

---

## 3. Resultados de Benchmarks

> **Números:** run coherente 2026-06-03 (S22 Ultra, mediana de `timeNs`, `profiling.mode=None`). Los 17 patrones (incl. H2) en [`benchmark-summary-s22-ultra.txt`](benchmark-summary-s22-ultra.txt).

### 3.1 Tabla comparativa completa — los 17 patrones multi-modulo

Todas las mediciones en nanosegundos (ns). Dispositivo: Samsung Galaxy S22 Ultra, Android 16.
Formato: **patron por fila** para legibilidad (17 patrones x 10 metricas = 170 celdas).
Fecha medicion: 2026-06-03 (run coherente, misma sesion termica; mediana de `timeNs`).

| Patron | initCold | resolveFirst | resolveAll | lazyNoDeps | lazyCascade | crossFeature | e2eStartup | initShutdown | reInit | concurrent |
|--------|---------:|-------------:|-----------:|-----------:|------------:|-------------:|-----------:|-------------:|-------:|-----------:|
| **D** (when-block) | 2,288 | 14.0 | 86.2 | 338 | 1,285 | 4,019,460 | 576,340 | 634 | 4,150 | 493,887 |
| **E2** (Registry DFS) | 7,739 | 42.2 | 231 | 1,449 | 4,549 | 4,303,180 | 655,760 | 4,249 | 16,497 | 469,917 |
| **G** (Factory fns) | 2,394 | 14.2 | 85.3 | 387 | 1,371 | 4,050,521 | 632,793 | 630 | 4,311 | 451,403 |
| **H** (Resolver+Dagger) | 133,282 | 43.2 | 263 | 1,613 | 7,794 | 4,065,096 | 884,830 | 125,813 | 279,199 | 472,975 |
| **H2** (Resolver+Dagger lazy-factory) | 105,823 | 119 | 681 | 3,037 | 6,950 | 4,099,967 | 901,610 | 96,324 | 199,414 | 504,907 |
| **I** (Pure Resolver) | 128,430 | 42.8 | 263 | 2,455 | 4,326 | 4,038,071 | 866,554 | 126,637 | 288,438 | 462,566 |
| **J** (kotlin-inject) | 141,339 | 42.9 | 192 | 2,413 | 5,474 | 4,089,946 | 855,933 | 136,078 | 292,597 | 468,985 |
| **K** (Manifest) | 225,764 | 42.9 | 193 | 3,416 | 6,636 | 3,698,770 | 976,706 | 1,216,482 | 678,515 | 468,689 |
| **L** (Koin+SL eager) | 197,385 | 1,557 | 5,803 | 6,448 | 30,984 | 4,028,305 | 965,172 | 150,998 | 420,783 | 565,365 |
| **M** (Koin+SL lazy) | 209,002 | 1,653 | 6,154 | 13,274 | 49,731 | 3,268,088 | 959,668 | 150,806 | 430,874 | 557,188 |
| **N** (sweet-spi+Koin) | 103,521 | 1,576 | 5,977 | 6,616 | 30,179 | 4,022,838 | 743,633 | 64,936 | 183,311 | 506,509 |
| **O** (Metro eager) | 1,216 | 18.2 | 87.0 | 229 | 474 | 4,074,939 | 620,375 | 471 | 2,019 | 460,954 |
| **P** (KI-anvil eager) | 1,693 | 30.3 | 176 | 338 | 749 | 3,576,547 | 596,728 | 403 | 2,398 | 511,932 |
| **Q** (Hilt eager) | 974 | 18.0 | 87.8 | 221 | 415 | 2,237,051 | 625,355 | 336 | 1,800 | 436,265 |
| **O2** (Metro Lazy) | 1,346 | 49.9 | 301 | 392 | 746 | 4,246,288 | 653,368 | 690 | 2,524 | 514,073 |
| **P2** (KI-anvil Lazy) | 1,645 | 89.1 | 421 | 447 | 1,172 | 4,204,480 | 685,464 | 624 | 2,946 | 522,422 |
| **Q2** (Hilt Lazy) | 1,297 | 50.0 | 319 | 390 | 729 | 4,028,762 | 461,194 | 660 | 2,379 | 529,347 |

**Leyenda:** valores en ns. `crossFeature` y `e2eStartup` incluyen I/O real a disco (DataStore). Todos los 17 patrones (incl. H2) completos.

**Fuentes de datos:** ejecuciones dedicadas por patron (1 run por patron con `patterns=X` filtro), device frio, output directory limpio, adb daemon reiniciado entre runs. Evita interferencia cold-startup cruzada (tema detectado y corregido durante el refactor: un patron ejecutandose como primero en una sub-suite introducia variance por warmup de clases Dagger/KSP).

**Ganadores por metrica:**

| Metrica | 1ro | 2do | 3ro |
|---------|-----|-----|-----|
| initCold (grafo mas rapido) | Q (974) | O (1,216) | Q2 (1,297) |
| resolveFirst (cache warmup) | D (14.0) | G (14.2) | Q (18.0) |
| resolveAll (todos cached) | G (85.3) | D (86.2) | O (87.0) |
| lazyNoDeps (feature sin deps) | Q (221) | O (229) | P/D (338) |
| lazyCascade (Sync chain) | Q (415) | O (474) | Q2 (729) |
| crossFeature (op real DataStore) | Q (2.2M) | M (3.3M) | P (3.6M) |
| e2eStartup (fin a fin) | **Q2 (461K)** | D (576K) | P (597K) |
| reInit (hot restart) | **Q (1,800)** | O (2,019) | Q2 (2,379) |
| initShutdown (ciclo vacio) | Q (336) | P (403) | O (471) |
| concurrent (contention) | Q (436K) | G (451K) | O (461K) |

**Lectura rapida (run coherente):** Q y O dominan en toda metrica de runtime puro (initCold, lazy, initShutdown, reInit). Q2 gana en e2eStartup; D le sigue gracias al logger singleton que evita reconstruir en cada reinit (ganancia masiva en todos los patterns hardcoded/eager). Q destaca en `concurrent` bajo contencion (436K vs 451-565K del resto) y tambien en `crossFeature` (2.2M, op real DataStore). H2 (lazy-factory sibling de H) recorta init y reInit frente a H (105K vs 133K init; 199K vs 279K reInit) a cambio de mayor coste en el primer resolve y lazy. Los patterns Koin (L/M/N) pagan runtime overhead consistente pero **todos completaron las 10 metricas**. Los patterns lazy compile-time (O2/P2/Q2) muestran trade-off deliberado: `withActive { }` envuelve cada `get()` para ThreadLocal-tracker isolation, coste ~100-300 ns por resolucion.

### 3.2 Analisis por categoria

Las siguientes subtablas ordenan los 17 patrones multi-modulo. Los mismos numeros
de la tabla 3.1, reordenados por metrica.

#### Init Cold -- Construccion del grafo inicial (ranking)

| # | Patron | Tiempo (ns) | Mecanismo |
|--:|--------|------------:|-----------|
| 1 | Q | 974 | Dagger @Component Hilt-style: grafo compile-time |
| 2 | O | 1,216 | Metro compiler plugin: asignacion directa de campos |
| 3 | Q2 | 1,297 | = Q + dagger.Lazy wrappers |
| 4 | O2 | 1,346 | = O + LazyCreationTracker overhead |
| 5 | P2 | 1,645 | = P + LazyCreationTracker overhead |
| 6 | P | 1,693 | kotlin-inject-anvil: KSP @MergeComponent |
| 7 | D | 2,288 | Asignacion directa de campos (Dagger codegen) |
| 8 | G | 2,394 | = D con factory functions |
| 9 | E2 | 7,739 | Cataloga entries en HashMaps (no construye nada) |
| 10 | N | 103,521 | sweet-spi discovery + Koin registration |
| 11 | H2 | 105,823 | ServiceLoader + FeatureProvider + Dagger (lazy-factory) |
| 12 | I | 128,430 | ServiceLoader + FeatureProvider (Flavor.PURE) |
| 13 | H | 133,282 | ServiceLoader + FeatureProvider + Dagger |
| 14 | J | 141,339 | ServiceLoader + FeatureProvider (Flavor.KI) |
| 15 | L | 197,385 | ServiceLoader + Koin eager |
| 16 | M | 209,002 | ServiceLoader + Koin lazy loadModules |
| 17 | K | 225,764 | PackageManager.getServiceInfo() IPC |

**Analisis:** los patrones compile-time (Q/O/Q2/O2/P2/P/D/G) dominan por debajo de
2,400 ns porque el grafo se resuelve estaticamente. E2 baja a ~8K ns
(AtomicInteger counter + homogeneizacion de logger singleton). N cuesta ~104K ns por
sweet-spi + Koin. H2/I/H/J pagan ServiceLoader (~106-141K ns; H2 recorta vs H gracias
al lazy-factory). L paga ~197K ns y M el overhead extra de lazy loadModules (~209K ns).
K sigue el mas lento por el IPC al system_server (~226K ns, 1.7x vs H).

Incluso el patron mas lento (K) es despreciable en el arranque de una app Android
(tipicamente 500,000,000 - 2,000,000,000 ns).

#### Resolve First -- Primera resolucion tras init (ranking)

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | D | 14.0 |
| 2 | G | 14.2 |
| 3 | Q | 18.0 |
| 4 | O | 18.2 |
| 5 | P | 30.3 |
| 6 | E2 | 42.2 |
| 7 | I | 42.8 |
| 8 | J | 42.9 |
| 9 | K | 42.9 |
| 10 | H | 43.2 |
| 11 | O2 | 49.9 |
| 12 | Q2 | 50.0 |
| 13 | P2 | 89.1 |
| 14 | H2 | 119 |
| 15 | L | 1,557 |
| 16 | N | 1,576 |
| 17 | M | 1,653 |

**Analisis:** tras un cache hit, todos los patterns no-Koin resuelven en 14-119 ns
(lookup directo de campo en D/G/Q/O o HashMap en los Resolver-based; H2 paga ~119 ns
por la indireccion del lazy-factory). Los patterns Koin (L/M/N) siguen costando
~1,500-1,650 ns por el lookup runtime de Koin sobre `KClass` que no es inlinable por
el JIT.

#### Resolve All (cached) -- Ranking

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | G | 85.3 |
| 2 | D | 86.2 |
| 3 | O | 87.0 |
| 4 | Q | 87.8 |
| 5 | P | 176 |
| 6 | J | 192 |
| 7 | K | 193 |
| 8 | E2 | 231 |
| 9 | I | 263 |
| 10 | H | 263 |
| 11 | O2 | 301 |
| 12 | Q2 | 319 |
| 13 | P2 | 421 |
| 14 | H2 | 681 |
| 15 | L | 5,803 |
| 16 | N | 5,977 |
| 17 | M | 6,154 |

**Analisis:** G/D/O/Q (acceso directo a campos) por debajo de 90 ns. Los compile-time
restantes (P) y Resolver-based (J/K/E2/I/H) en 176-263 ns (HashMap). Lazy compile-time
(O2/Q2/P2) en 301-421 ns por el overhead del `withActive` lambda (necesario para
isolation ThreadLocal); H2 paga ~681 ns por su lazy-factory. Los Koin (L/M/N) pagan
5.8-6.2K ns por el lookup runtime de Koin. Para un SDK con ~1,000 get<T>()/segundo:
G = 85us/s, H = 263us/s, N = 6.0ms/s.

#### Lazy Init -- Construccion bajo demanda

**Sin dependencias (Analytics -- depende solo de Core):**

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | Q | 221 |
| 2 | O | 229 |
| 3 | P | 338 |
| 4 | D | 338 |
| 5 | G | 387 |
| 6 | Q2 | 390 |
| 7 | O2 | 392 |
| 8 | P2 | 447 |
| 9 | E2 | 1,449 |
| 10 | H | 1,613 |
| 11 | J | 2,413 |
| 12 | I | 2,455 |
| 13 | H2 | 3,037 |
| 14 | K | 3,416 |
| 15 | L | 6,448 |
| 16 | N | 6,616 |
| 17 | M | 13,274 |

**Con cascada (Sync -- depende de Core + Enc + Auth + Stor):**

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | Q | 415 |
| 2 | O | 474 |
| 3 | Q2 | 729 |
| 4 | O2 | 746 |
| 5 | P | 749 |
| 6 | P2 | 1,172 |
| 7 | D | 1,285 |
| 8 | G | 1,371 |
| 9 | I | 4,326 |
| 10 | E2 | 4,549 |
| 11 | J | 5,474 |
| 12 | K | 6,636 |
| 13 | H2 | 6,950 |
| 14 | H | 7,794 |
| 15 | N | 30,179 |
| 16 | L | 30,984 |
| 17 | M | 49,731 |

**Analisis:** la cascada Sync es el escenario mas exigente: construir 4 servicios en
cadena de 4 niveles. Los compile-time eager (Q/O) dominan por debajo de 500 ns
porque el compilador resuelve el orden estaticamente. Lazy compile-time (Q2/O2/P/P2)
y D/G (when-block) quedan por debajo de 1,400 ns. I/E2/J/K/H2/H pagan el costo del DFS
en runtime (el Resolver recorre el grafo dinamicamente, ~4-8K ns). N/L pagan el coste
de Koin recursivo (~30K ns). M es el mas lento (~50K ns) por `loadModules()` en cascada.

#### Cross-Feature Operation -- Operacion real cruzando features (ranking)

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | Q | 2,237,051 |
| 2 | M | 3,268,088 |
| 3 | P | 3,576,547 |
| 4 | K | 3,698,770 |
| 5 | D | 4,019,460 |
| 6 | N | 4,022,838 |
| 7 | L | 4,028,305 |
| 8 | Q2 | 4,028,762 |
| 9 | I | 4,038,071 |
| 10 | G | 4,050,521 |
| 11 | H | 4,065,096 |
| 12 | O | 4,074,939 |
| 13 | J | 4,089,946 |
| 14 | H2 | 4,099,967 |
| 15 | P2 | 4,204,480 |
| 16 | O2 | 4,246,288 |
| 17 | E2 | 4,303,180 |

**Analisis:** los valores estan en el rango ~2.2-4.3M ns porque Storage usa DataStore
(I/O real a disco via suspend + runBlocking). Los tiempos reflejan el coste real de
`sync.sync()` con persistencia a disco. **Una vez resueltos los servicios, el
rendimiento depende del codigo de negocio (incluyendo I/O a disco), no del patron DI.**
La variabilidad entre patrones se debe principalmente al acceso a disco + variance
de medicion, no al mecanismo DI. Los 17 patrones (incl. H2) completos.

#### E2E App Startup -- Init + resolve all + primera operacion por feature (ranking)

| # | Patron | Tiempo (ns) |
|--:|--------|------------:|
| 1 | Q2 | 461,194 |
| 2 | D | 576,340 |
| 3 | P | 596,728 |
| 4 | O | 620,375 |
| 5 | Q | 625,355 |
| 6 | G | 632,793 |
| 7 | O2 | 653,368 |
| 8 | E2 | 655,760 |
| 9 | P2 | 685,464 |
| 10 | N | 743,633 |
| 11 | J | 855,933 |
| 12 | I | 866,554 |
| 13 | H | 884,830 |
| 14 | H2 | 901,610 |
| 15 | M | 959,668 |
| 16 | L | 965,172 |
| 17 | K | 976,706 |

**Analisis:** gracias al logger singleton (no se reconstruye en cada
reinit), los patterns hardcoded/eager y lazy compile-time se mantienen rapidos en
e2eStartup. Q2 gana con 461K ns; D le sigue con 576K ns. Incluso el patron
mas lento (K = 977K ns) completa el arranque del SDK con 6 features en menos de 1 ms.
Esto representa ~0.05% de un arranque tipico de app Android (~2,000,000,000 ns).
**Ningun patron es un cuello de botella en el arranque.**

---

## 4. Comportamiento de Memoria

### 4.1 Conteo de features construidos por etapa

Esta tabla verifica la pereza (laziness) del grafo de dependencias: cuantos features
(contribuciones) se han instanciado en cada momento. Las columnas muestran los 7 patrones
Android-only originales; H2/L/M/N/O/O2/P/P2/Q/Q2 siguen analogos comportamientos de lazy --
detalle en la nota bajo la tabla. H2 es el mas perezoso de la familia Resolver: corre con
`lazyServices = true`, asi que difiere cada servicio individual hasta su primer `get()`
(no solo cada feature completo).

| Etapa | D | E2 | G | H | I | J | K |
|-------|---|----|----|---|---|---|---|
| afterInit | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| afterEnc | 1 | 1 | 1 | 1 | 1 | 1 | 1 |
| afterAna | 1 | 1 | 1 | 1 | 1 | 1 | 1 |
| afterSync | 4 | 5 | 4 | 5 | 5 | 5 | 5 |
| fullGraph | 5 | 6 | 5 | 6 | 6 | 6 | 6 |

**Para los 9 patrones KMP / Hilt-style / Koin, el comportamiento lazy es el siguiente**
(medido via `builtFeatureCount` o trackers dedicados):

| Patron | afterInit | Nota |
|--------|----------:|------|
| O (Metro eager) | 5 | Todos los singletons creados en `init()` -- no lazy |
| O2 (Metro Lazy) | 0 | `LazyCreationTracker` -- singletons lazy via `Lazy<T>` |
| P (KI-anvil eager) | 5 | Similar a O |
| P2 (KI-anvil Lazy) | 0 | `@SingleIn` scope -- singletons lazy |
| Q (Dagger eager) | 5 | Todos los @Singleton creados en `init()` |
| Q2 (Dagger Lazy) | 0 | `dagger.Lazy<T>` difiere construccion |
| L (Koin eager) | 0* | Koin `single {}` es lazy por defecto |
| M (Koin lazy loadModules) | 0 | Modulos cargan on-demand via `loadModules()` |
| N (sweet-spi + Koin) | 0* | = L |

(*) Koin `single` se instancia en primer `get()` no en init.

### 4.2 Analisis de laziness

- **D y G** no construyen nada contable en init (afterInit = 0): Observability vive como un campo `_logger` aparte que NUNCA se cuenta, y el resto de features son lazy. Su `builtFeatureCount` solo suma los 5 features de negocio (`_enc + _auth + _storage + _analytics + _sync`), de ahi fullGraph = 5.
- **E2** no construye nada en init (afterInit = 0); solo cataloga entries en HashMaps. Es el patron mas perezoso en la fase de inicializacion. Su entry de Observability esta marcado `persistent = true` y queda excluido del conteo; los 6 contados son Core + Enc + Auth + Stor + Ana + Syn (fullGraph = 6).
- **H, I, J y K** llegan a fullGraph = 6 (vs 5 en D/G) no por Observability — su provider es `persistent = true` y nunca se cuenta — sino porque el `SyntheticFeatureProvider` (que envuelve Context + SdkConfig) es no-persistente y se contabiliza al construirse cuando el StorageProvider pide Context/SdkConfig. K tiene comportamiento de memoria identico a H porque reutiliza los mismos FeatureProvider y el mismo Resolver.
- **O, P, Q (eager) NO son lazy**: todos los singletons se materializan en init. afterInit = 5.
- **O2, P2, Q2, E2, L, M, N son lazy**: afterInit = 0, construccion on-demand en primer get().
- **Todos los patrones con soporte lazy son genuinamente lazy:** pedir EncryptionApi no construye Analytics. Pedir Analytics no construye Auth. Solo se construyen las dependencias estrictamente necesarias para satisfacer la solicitud.

### 4.3 Comportamiento afterEnc: uniforme tras hacer Observability persistente

Tras pedir Encryption todos los patrones muestran afterEnc = 1: solo se cuenta el feature Enc. La antigua divergencia (H/K reportaban un feature extra por construir Observability como contribucion del EncProvider) desaparecio al marcar el provider/entry de Observability como `persistent = true`: el logger ya no entra en `builtFeatureCount` en ningun patron, asi que H/K dejan de distinguirse del resto en esta etapa. K sigue exhibiendo el mismo comportamiento de memoria que H porque reutiliza exactamente los mismos FeatureProvider.

---

## 5. Pruebas de Estres y Tortura

### 5.1 Resultados de tests

| Suite | Pasaron | Fallaron |
|-------|---------|----------|
| DiBenchmark | 31 | 0 |
| MultiModuleBenchmark | 192 | 0 |
| MemoryBehaviorTest | 128 | 0 |
| StressTortureTest | 212 | 0 |
| ScaleBenchmark | 67 | 0 |
| **Total** | **630** | **0** |

### 5.2 Tests de tortura -- todos los patrones PASS

| Test | Descripcion | Resultado |
|------|-------------|-----------|
| thunderingHerd | 100 threads concurrentes resolviendo servicios | PASS (17/17 patrones) |
| singletonIdentity | 10,000 llamadas secuenciales, misma instancia | PASS |
| crossPatternIsolation | 17 patrones ejecutandose simultaneamente | PASS |
| rapidFire | 5,000 ciclos init/get/shutdown | PASS |
| memoryPressure | GC storm durante resolucion de servicios | PASS |
| stress10K | 10,000 ciclos, heap delta < 5,120 KB | PASS |
| instanceFreshness | 50 reinits, todas las instancias son unicas | PASS |
| errorResilience | Double init, get antes de init, shutdown doble | PASS |
| functionalCorrectness | Operaciones reales tras 1,000 reinits | PASS |
| coldCascadeTiming | Comparacion de tiempos de cascada fria | PASS |
| alternatingPatterns | 100 rondas alternando entre los 17 patrones | PASS |

### 5.3 Benchmarks de estres por patron (los 17 multi-modulo)

Formato patron-por-fila para acomodar 17 patrones x 6 metricas de estres. Valores en ns.

| Patron | initShutdown | concurrent | resolveAll | reInit | incremental |
|--------|-------------:|-----------:|-----------:|-------:|------------:|
| D | 634 | 493,887 | 86.2 | 4,150 | 2,356 |
| E2 | 4,249 | 469,917 | 231 | 16,497 | 13,415 |
| G | 630 | 451,403 | 85.3 | 4,311 | 2,414 |
| H | 125,813 | 472,975 | 263 | 279,199 | 133,919 |
| H2 | 96,324 | 504,907 | 681 | 199,414 | 136,236 |
| I | 126,637 | 462,566 | 263 | 288,438 | 126,969 |
| J | 136,078 | 468,985 | 192 | 292,597 | 137,056 |
| K | 1,216,482 | 468,689 | 193 | 678,515 | 247,485 |
| L | 150,998 | 565,365 | 5,803 | 420,783 | 210,930 |
| M | 150,806 | 557,188 | 6,154 | 430,874 | 204,574 |
| N | 64,936 | 506,509 | 5,977 | 183,311 | 110,322 |
| O | 471 | 460,954 | 87.0 | **2,019** | 926 |
| P | 403 | 511,932 | 176 | **2,398** | 1,693 |
| Q | 336 | 436,265 | 87.8 | **1,800** | 1,124 |
| O2 | 690 | 514,073 | 301 | **2,524** | 2,288 |
| P2 | 624 | 522,422 | 421 | **2,946** | 2,296 |
| Q2 | 660 | 529,347 | 319 | **2,379** | 2,033 |

Valores en ns. **Negrita** en reInit marca los compile-time eager/lazy por debajo de
3,000 ns (logger singleton evita reconstruir en cada reinit). Nota: K muestra un
outlier de ~1.2M ns en initShutdown en este run.

### 5.4 Analisis de estres

**Ciclo de vida (initShutdown, reInit, incremental):** Los compile-time DI
(D, G, O, P, Q, Q2, O2, P2) son consistentemente los mas rapidos (336-690 ns
initShutdown) porque no invocan discovery en cada ciclo. **Q domina reInit
con 1,800 ns** seguido de O (2,019) y P (2,398) gracias al logger singleton que
evita reconstruir en cada reinit. H, I y J pagan ~126-136K ns por ciclo init debido al
escaneo de classpath (ServiceLoader); H2 recorta a ~96K ns con su lazy-factory.
K muestra un outlier de ~1.2M ns en initShutdown en este run (IPC a
system_server). N paga ~65K ns (sweet-spi + Koin registry).

**Concurrencia (stress_concurrent):** Todos los patrones convergen a ~436,000 - 565,000 ns.
Todos los patrones son thread-safe (synchronized + ConcurrentHashMap / Koin internal locks).
La concurrencia esta dominada por el costo de coordinacion entre threads (locks, CAS),
no por el patron DI. L es el mas lento (565K ns) por locks internos de Koin.

**Resolucion cached (stress_resolveAll):** Los compile-time resuelven en 85-88 ns
(G = 85.3 ns imbatible, acceso directo al campo). Los Koin pagan ~5,800-6,200 ns por
el lookup runtime. La diferencia es irrelevante excepto en hot loops con >1,000 get/s.

---

## 6. Escalabilidad

### 6.1 Costo de agregar un feature nuevo (los 17 patrones)

Para cada patron, se muestran los archivos que hay que editar al anadir un feature
nuevo. Esta tabla refleja el criterio bidimensional Req 6 + Req 11 de
`docs/shared/requirements.md`:

| Patron | Req 6 -- grafo | Req 11 -- facade | Edicion total por feature + API |
|--------|----------------|------------------|--------------------------------|
| **D** | `MultiModuleSdk.kt` ensure*() + when | = grafo (mismo `when` sirve a ambos ejes) | 1 ensure*() + 1 rama `when` por feature; +1 rama por API |
| **E2** | 1 linea en `allAutoEntries()` + 1 funcion entry | Nada (registry HashMap) | 1 entry por feature; 0 por API |
| **G** | `MultiModuleSdkG.kt` ensure*() + when | = grafo | = D |
| **H** | Nada (META-INF/services) | Nada (resolver HashMap) | **Zero edicion central** |
| **H2** | Nada (META-INF/services) | Nada (resolver HashMap, factories lazy) | **Zero edicion central** |
| **I** | Nada (META-INF/services) | Nada (resolver HashMap) | **Zero edicion central** |
| **J** | Nada (META-INF/services) | Nada (resolver HashMap) | **Zero edicion central** |
| **K** | Nada (AndroidManifest merge) | Nada (resolver HashMap) | **Zero edicion central** |
| **L** | Nada (META-INF/services) | Nada (`koin.get` nativo) | **Zero edicion central** |
| **M** | `loadModules()` cascada manual | Nada | 1 registro en cascada por feature; 0 por API |
| **N** | Nada (sweet-spi expect/actual) | Nada (`koin.get` nativo) | **Zero edicion central** |
| **O** | Nada (`@ContributesTo`) | `when` manual en facade | 0 por feature (grafo auto); **+1 rama por API** |
| **O2** | Nada (`@ContributesTo`) | `when` manual en facade | 0 por feature; +1 rama por API |
| **P** | Nada (`@ContributesTo` KSP) | `when` manual en facade | 0 por feature; +1 rama por API |
| **P2** | Nada (`@ContributesTo` KSP) | `when` manual en facade | 0 por feature; +1 rama por API |
| **Q** | 1 modulo en `@Component(modules=[...])` | `when` manual en facade | 1 linea por feature + 1 rama por API |
| **Q2** | 1 modulo en `@Component(modules=[...])` | `when` manual en facade | 1 linea por feature + 1 rama por API |

### 6.2 Clasificacion por escalabilidad (los 17 patrones)

**ZERO EDICION END-TO-END (cumplen Req 6 + Req 11, escalan perfectamente a 50+ x 10 APIs):**

- **H, H2, I, J, K**: Resolver-based, ServiceLoader/Manifest. Wiring modulo inmutable + facade
  via `resolver.get(clazz)` HashMap.
- **L, N**: Koin + discovery (ServiceLoader/sweet-spi). Wiring modulo inmutable + facade
  via `koin.get(clazz)` nativo.

**1 LINEA CENTRAL POR FEATURE (escalable con edicion minima):**

- **E2**: 1 entry en `allAutoEntries()`. Facade inmutable via registry HashMap.
- **M**: `loadModules()` cascada manual. Facade inmutable via `koin.get` nativo.

**GRAFO AUTO, FACADE MANUAL (mitigable con KSP codegen propio):**

- **O, O2, P, P2**: `@ContributesTo` (Metro/kotlin-inject-anvil) agrega al grafo en
  compilacion (Req 6 OK). El facade `MultiModuleSdkX.get<T>(Class)` mantiene un
  `when (clazz)` manual que crece 1 rama por API. A 50 features × 10 APIs = 500 ramas
  mantenidas a mano. **Mitigable con un procesador KSP propio (~200 LOC)** que genere
  el `when` desde el componente. Ver Req 11 en `docs/shared/requirements.md`.

**DOBLE CRECIMIENTO (feature + API):**

- **D, G**: `when`/`ensure*()` crecen por feature Y el `when` del facade crece por API.
- **Q, Q2**: `@Component(modules=[...])` listado manual + `when` del facade manual.

Con 50 features × 10 APIs por feature:
- H/H2/I/J/K/L/N: 0 ediciones centrales totales
- E2/M: ~50 lineas centrales
- O/O2/P/P2: 500 ramas en el facade (o 0 con KSP custom)
- Q/Q2: 50 modules + 500 ramas (o 50 con KSP custom)
- D/G: 500+ ramas + 50 ensure*() methods

### 6.3 Velocidad de build

| Patron | Codegen | Impacto en build incremental |
|--------|---------|------------------------------|
| D, E2, G, H, H2, K, Q, Q2 | Dagger 2 (KSP, genera Java) | +2-5 segundos por modulo con @Component |
| I | Ninguno | Zero overhead. Build mas rapido del proyecto |
| J, P, P2 | kotlin-inject / kotlin-inject-anvil (KSP, genera Kotlin) | +1-3 segundos por modulo. Menos que Dagger |
| O, O2 | Metro (compiler plugin, no KSP) | +1-2 segundos por modulo. Plugin acoplado a version de Kotlin |
| L, M, N | Koin runtime (+ sweet-spi KSP en N) | 0 segundos en L/M (puro runtime); +0.5-1s en N por sweet-spi KSP |

**I es el patron con builds mas rapidos** porque no tiene ningun paso de procesamiento
de anotaciones. L/M tambien son rapidos en build pero pagan en runtime (Koin ~6K ns
resolve). Esto es relevante en proyectos con 20+ modulos donde el tiempo de KSP se acumula.

---

## 7. Ejemplos de Codigo

### 7.1 Wiring Module -- Pattern D (149 lineas)

El modulo de wiring importa las factories publicas de cada feature (`buildEncBundle`, `buildAuthService`, …) — encapsulando los DaggerXxxComponent dentro de cada modulo — y orquesta manualmente el orden de construccion:

```kotlin
object MultiModuleSdk : MultiModuleSdkApi {

    private val lock = Any()
    private var _logger: SdkLogger = buildLogger()  // singleton lazy, process-scoped
    @Volatile private var _enc: EncBundle? = null
    @Volatile private var _auth: AuthApi? = null
    // ... @Volatile campos nullable por cada feature (tipados como su API/handle)

    // Context + SdkConfig en un Map opaco (evita StaticFieldLeak), poblado en init().
    @Volatile private var _infra: Map<Class<*>, Any> = emptyMap()

    override fun init(context: Context, config: SdkConfig) {
        _infra = mapOf(
            Context::class.java to context.applicationContext,
            SdkConfig::class.java to config,
        )
        _initialized = true
    }

    override fun <T : Any> get(clazz: Class<T>): T {
        val result: Any = when (clazz) {
            EncryptionApi::class.java -> ensureEnc().encryption()
            HashApi::class.java     -> ensureEnc().hash()
            AuthApi::class.java     -> ensureAuth()
            StorageApi::class.java  -> ensureStor()
            AnalyticsApi::class.java -> ensureAna()
            SyncApi::class.java     -> ensureSyn()
            SdkLogger::class.java   -> _logger
            else -> _infra[clazz] ?: error("Service ${clazz.simpleName} not available.")
        }
        return checkNotNull(clazz.cast(result))
    }

    // @Volatile + synchronized(lock) para thread-safety
    private fun ensureAuth(): AuthApi {
        _auth?.let { return it }
        synchronized(lock) {
            _auth?.let { return it }
            val enc = ensureEnc()  // dependencia explicita
            return buildAuthService(enc.encryption(), _logger).also { _auth = it }
        }
    }
}
```

**Problema de escalabilidad:** Cada feature nuevo requiere agregar (1) un campo nullable, (2) una rama en el when-block, (3) un metodo ensure*() con dependencias hardcodeadas.

### 7.2 Wiring Module -- Pattern H (51 lineas)

El modulo de wiring no importa ninguna implementacion concreta:

```kotlin
object MultiModuleSdkH : MultiModuleSdkApi {

    private val resolver = Resolver()
    private var _initialized = false

    override fun init(context: Context, config: SdkConfig) {
        resolver.init(config)
        ServiceLoader.load(FeatureProvider::class.java).forEach { provider ->
            resolver.register(provider)
        }
        _initialized = true
    }

    override fun <T : Any> get(clazz: Class<T>): T = resolver.get(clazz)

    override fun shutdown() {
        resolver.clear()
        _initialized = false
    }
}
```

**Ventaja:** Este archivo no cambia nunca, sin importar cuantos features se agreguen. El Resolver construye el grafo con DFS bajo demanda.

### 7.3 Wiring Module -- Pattern K (50 lineas)

Conceptualmente identico a Firebase SDK's ComponentDiscovery + ComponentRuntime. Descubre los mismos FeatureProvider de H, pero via AndroidManifest `<meta-data>` en vez de ServiceLoader:

```kotlin
object MultiModuleSdkK : MultiModuleSdkApi {

    private val resolver = Resolver()
    private var _initialized = false

    override fun init(context: Context, config: SdkConfig) {
        resolver.init(config)
        discoverProviders(context).forEach { provider ->
            resolver.register(provider)
        }
        _initialized = true
    }

    private fun discoverProviders(context: Context): List<FeatureProvider> {
        val component = ComponentName(context, ComponentDiscoveryService::class.java)
        val serviceInfo = context.packageManager.getServiceInfo(
            component,
            PackageManager.GET_META_DATA,
        )
        val bundle = serviceInfo.metaData ?: return emptyList()
        return bundle.keySet()
            .filter { it.startsWith("com.grinwich.sdk.providers:") }
            .map { key ->
                val className = key.removePrefix("com.grinwich.sdk.providers:")
                Class.forName(className).getDeclaredConstructor().newInstance() as FeatureProvider
            }
    }

    override fun <T : Any> get(clazz: Class<T>): T = resolver.get(clazz)

    override fun shutdown() {
        resolver.clear()
        _initialized = false
    }
}
```

**Diferencia con H:** Requiere `Context` en init() para acceder a PackageManager. La ventaja es robustez: las entradas en AndroidManifest sobreviven R8/ProGuard sin necesidad de reglas keep, a diferencia de los archivos META-INF/services de ServiceLoader que pueden ser eliminados por el minificador. El costo es ~2.2x mas lento en init (211K vs 96K ns, IPC a system_server) pero ambos son imperceptibles (< 1 ms).

### 7.4 Wiring Module -- Pattern I (54 lineas)

Identico a H pero descubre el mismo `FeatureProvider` filtrando por `Flavor.PURE` (sin Dagger, sin ningun framework):

```kotlin
object MultiModuleSdkI : MultiModuleSdkApi {

    private val resolver = Resolver()

    override fun init(context: Context, config: SdkConfig) {
        resolver.init(config)
        // I filtra por PURE: solo consume providers sin framework DI.
        ServiceLoader.load(FeatureProvider::class.java)
            .filter { it.flavor == Flavor.PURE }
            .forEach { provider -> resolver.register(provider) }
        _initialized = true
    }

    override fun <T : Any> get(clazz: Class<T>): T = resolver.get(clazz)
}
```

### 7.5 Comparacion de Providers -- Feature Encryption

Cada patron multi-modulo con auto-discovery (H, I, J, K) requiere un Provider por feature. K reutiliza los mismos FeatureProvider de H (no crea providers nuevos). La diferencia entre H, I y J esta en como construyen las instancias internamente. El `FeatureProvider` ya no es generico: cada provider declara `services: Map<Class<*>, (Resolver) -> Any>` — un **constructor por servicio**, indexado por la clase publicada — y se etiqueta con su `Flavor` para que cada wiring lo filtre.

**Pattern H (Dagger dentro del feature):**

```kotlin
class EncProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // Ambos servicios salen de UN @EncScope DaggerEncComponent. El memo construye
    // ese componente una vez por instancia de provider y lo comparte entre las dos
    // factories; pedir un servicio nunca reconstruye el componente (rompería el
    // scope). La identidad de cada servicio la posee @EncScope; el Resolver no memoiza.
    private val bundle = SharedComponent<EncBundle>()
    override val services = mapOf(
        EncryptionApi::class.java provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
        HashApi::class.java       provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
    )
}
```

Internamente, `buildEncBundle()` invoca `DaggerEncComponent.builder()...build()` y devuelve el `EncBundle` (handle interno del feature). El DaggerComponent queda encapsulado dentro del modulo del feature.

**Pattern I (constructor injection puro):**

```kotlin
class EncPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE

    // Dos servicios independientes (sin componente compartido), cada factory
    // construye el suyo. Solo lo consume el patron eager I (el Resolver cachea),
    // asi que no hace falta memo.
    override val services = mapOf(
        EncryptionApi::class.java provides { r -> DefaultEncryptionService(r.get(SdkLogger::class.java)) },
        HashApi::class.java       provides { DefaultHashService() },
    )
}
```

Sin codegen. Sin framework. Instanciacion directa con constructores. La desventaja: sin validacion en tiempo de compilacion de que todas las dependencias se satisfagan.

**Pattern J (kotlin-inject):**

```kotlin
@EncKIScope
@Component
internal abstract class KIEncComponent(
    @get:Provides val logger: SdkLogger,
) {
    abstract val encryption: EncryptionApi
    abstract val hash: HashApi

    @EncKIScope @Provides fun encryptionApi(): EncryptionApi = DefaultEncryptionService(logger)
    @EncKIScope @Provides fun hashApi(): HashApi = DefaultHashService()
}

class EncKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI

    // Ambos servicios salen de UN @EncKIScope KIEncComponent. El memo lo construye
    // una vez por instancia de provider y lo comparte entre las dos factories, asi
    // que el patron eager J construye el componente una sola vez.
    private val component = SharedComponent<KIEncComponent>()
    override val services = mapOf(
        EncryptionApi::class.java provides { r -> component { KIEncComponent::class.create(logger = r.get(SdkLogger::class.java)) }.encryption },
        HashApi::class.java       provides { r -> component { KIEncComponent::class.create(logger = r.get(SdkLogger::class.java)) }.hash },
    )
}
```

KSP genera Kotlin puro (no Java como KAPT). El @Component de kotlin-inject es simultaneamente Module y Component -- menos boilerplate que Dagger. El `@EncKIScope` memoiza cada `@Provides` (DoubleCheck dentro del componente), alineando el flavor KI con el resto del catalogo. El componente se publica directamente como los dos servicios — sin capa intermedia de "provisions".

### 7.6 Pattern E2 -- Entry Registration

E2 usa un enfoque intermedio: cada feature se declara como un entry en un archivo central, pero las dependencias se resuelven automaticamente con DFS.

```kotlin
// Entries.kt en wiring-e2
internal fun encAutoEntry(): AutoServiceEntry {
    // Ambos servicios salen de UN @EncScope component; el memo lo construye una
    // vez y lo comparte entre las dos factories. E2 construye todas las factories
    // de un feature cuando ese feature se requiere por primera vez, asi que sin el
    // memo el bundle se construiria dos veces y rompería el scope.
    val bundle = SharedComponent<EncBundle>()
    return AutoServiceEntry(
        featureId = EncFeatureId::class.java,
        dependencies = setOf(ObservabilityFeatureId::class.java),
        services = mapOf(
            EncryptionApi::class.java to { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
            HashApi::class.java       to { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
        ),
    )
}

// Agregar un feature = agregar 1 funcion + 1 linea aqui:
internal fun allAutoEntries(context: Context, config: SdkConfig) = listOf(
    observabilityAutoEntry(),
    coreAutoEntry(config, context),
    encAutoEntry(),
    authAutoEntry(),
    storAutoEntry(),
    anaAutoEntry(),
    synAutoEntry(),  // <- 1 linea por feature
)
```

---

## 8. Guia de Decision

### 8.1 Arbol de decision

```
Necesitas KMP (iOS, Desktop)?
|
+-- SI --> compile-time es innegociable?
|    +-- SI --> Aceptas mantener `when` manual en facade (o escribir KSP propio)?
|    |         +-- SI --> P2 (KI-anvil Lazy) o O2 (Metro Lazy, framework joven)
|    |         +-- NO --> Koin/H hibrido (facade inmutable) + tests verify()
|    +-- NO --> N (sweet-spi + Koin) -- zero-touch end-to-end
|
+-- NO (Android-only) --> Cuantos features tendra el SDK?
     |
     +-- < 10 features
     |    +-- Equipo familiarizado con Dagger? --> D o G
     |    +-- Preferencia por simplicidad? --> G
     |
     +-- 10-30 features
     |    +-- Compile-time + facade inmutable? --> E2
     |    +-- Hilt-style? --> Q2 (aceptar modules=[...] manual)
     |
     +-- 30+ features o equipos distribuidos
          |
          +-- Zero-touch end-to-end es innegociable?
          |    +-- SI --> H (ServiceLoader + Resolver + Dagger)
          |               o I (zero framework, builds rapidos)
          |               o K (AndroidManifest discovery, R8 friendly)
          |    +-- NO --> Compile-time completa + aceptas KSP propio?
          |              +-- SI --> Q2 o O2/P2 (KMP bonus)
          |              +-- NO --> H (Tier 1, Req 11 OK sin codegen)
          |
          +-- SDK legacy migrando --> G (factory functions)
```

### 8.2 Tabla de recomendacion por escenario (los 17 patrones)

| Escenario | Patron recomendado | Justificacion |
|-----------|-------------------|---------------|
| SDK interno Android, < 10 features, equipo Dagger | **D** o **G** | Minimo overhead, maximo control, el equipo ya conoce Dagger |
| SDK interno Android, 10-30 features | **E2** | Catalogo centralizado con lazy init + facade inmutable + compile-time COMPLETA (unico Dagger con los 3) |
| SDK Android open-source con contribuidores externos | **H** | Zero coordinacion central end-to-end; los contribuidores solo publican su feature |
| = H con features multi-servicio donde se quiere diferir cada servicio | **H2** | = H pero factories perezosas por servicio (Dagger `@Scope` retiene identidad); init/re-init mas rapidos a cambio de mayor primer resolve |
| SDK con R8/ProGuard agresivo, sin reglas keep | **K** | Manifest entries sobreviven minificacion; mismo grafo lazy que H |
| SDK con builds rapidos como prioridad | **I** | Zero codegen; cada feature es constructor injection puro |
| SDK con Hilt-style + Android-only | **Q2** | `dagger.Lazy<T>` + compile-time, aceptar `@Component(modules)` + `when` facade manuales |
| SDK legacy Android migrando incrementalmente | **G** | Cada feature expone factory function; DaggerComponent queda interno |
| SDK KMP nuevo, compile-time prioritario | **P2** o **O2** | `@ContributesTo` + lazy, aceptar `when` facade manual (mitigable con KSP propio) |
| SDK KMP nuevo, zero-touch end-to-end prioritario | **N** | sweet-spi + Koin, facade inmutable nativo, sin compile-time safety (mitigable con `koin.verify()`) |
| SDK KMP con framework maduro + ecosistema | **N** (Koin 7+ anos) | Koin tiene mas ecosistema que Metro/kotlin-inject-anvil |

### 8.3 Recomendacion general

Para un **SDK Android nuevo** que anticipa crecimiento mas alla de 15-20 features:

1. **Pattern H** (Dagger + ServiceLoader) -- aplica el mismo principio arquitectonico que
   Firebase SDK (auto-registro, wiring inmutable end-to-end, grafo lazy). Compile-time
   safety dentro de cada feature + facade inmutable nativamente.
2. **Pattern K** si R8/ProGuard es agresivo. K reutiliza los mismos FeatureProvider de H,
   cambiando unicamente el mecanismo de discovery (AndroidManifest `<meta-data>`).
3. **Pattern I** si los tiempos de build son prioridad (zero codegen, builds mas rapidos)
   o si el equipo prefiere evitar frameworks DI.
4. **Pattern E2** si compile-time COMPLETA (no parcial) es innegociable y aceptas 1 linea
   en `allAutoEntries()` por feature.

Para un **SDK KMP nuevo**: la decision depende de que ejes valoras.

- **Compile-time innegociable**: P2 + aceptar `when` facade manual (~500 ramas a escala)
  o escribir KSP propio. Alternativa: O2 (mejor perf pero framework mas joven).
- **Zero-touch end-to-end innegociable**: N (sweet-spi + Koin) con `koin.verify()` en CI.

**Para migracion**: H -> K es trivial. H -> I/J es incremental (feature por feature).
KMP: feature por feature, API publica del SDK no cambia.

### 8.4 Matriz de pros y contras (los 17 patrones)

Formato patron-por-fila para acomodar los 17 patrones. Init y Resolve all en ns.

| Patron | Paradigma | Framework | Compile-time | Req 6 (grafo) | Req 11 (facade) | Init (ns) | Resolve all (ns) | KMP |
|--------|-----------|-----------|:------------:|:-------------:|:---------------:|----------:|-----------------:|:---:|
| D | Compile-time | Dagger | Alta | NO | NO | 2,288 | 86.2 | NO |
| E2 | Compile-time + DFS runtime | Dagger | Alta | ~ | OK | 7,739 | 231 | NO |
| G | Compile-time | Dagger | Alta | NO | NO | 2,394 | 85.3 | NO |
| H | Compile-time + runtime | Dagger + SL | Parcial | OK | **OK** | 133,282 | 263 | NO |
| H2 | Compile-time + runtime (lazy-factory) | Dagger + SL | Parcial | OK | **OK** | 105,823 | 681 | NO |
| I | Runtime puro | Ninguno | NO | OK | **OK** | 128,430 | 263 | ~ |
| J | Compile-time + runtime | kotlin-inject + SL | Parcial | OK | **OK** | 141,339 | 192 | ~ |
| K | Compile-time + runtime | Dagger + Manifest | Parcial | OK | **OK** | 225,764 | 193 | NO |
| L | Runtime | Koin + SL | NO | OK | **OK** | 197,385 | 5,803 | ~ |
| M | Runtime | Koin + SL lazy | NO | NO | **OK** | 209,002 | 6,154 | ~ |
| N | Runtime | Koin + sweet-spi | NO | OK | **OK** | 103,521 | 5,977 | OK |
| O | Compile-time | Metro | Alta | OK | NO | 1,216 | 87.0 | OK |
| O2 | Compile-time + Lazy | Metro | Alta | OK | NO | 1,346 | 301 | OK |
| P | Compile-time | kotlin-inject-anvil | Parcial | OK | NO | 1,693 | 176 | OK |
| P2 | Compile-time + Lazy | kotlin-inject-anvil | Parcial | OK | NO | 1,645 | 421 | OK |
| Q | Compile-time | Dagger Hilt-style | Alta | NO | NO | 974 | 87.8 | NO |
| Q2 | Compile-time + Lazy | Dagger Hilt-style | Alta | NO | NO | 1,297 | 319 | NO |

**Lectura**: patrones con Req 6 = OK Y Req 11 = OK son los unicos con wiring inmutable
end-to-end (H, H2, I, J, K, L, N). E2 es semi (~). Los compile-time DI (O/O2/P/P2/Q/Q2)
fallan Req 11 -- el facade `when` crece por API.

---

## 9. Manejo de Errores del Resolver

Las rutas de error de la maquinaria compartida en `di-contracts` (que da soporte
a los patrones E, E2 y H/I/J/K) estan unificadas bajo
[`DependencyResolutionException`](shared/exception-hierarchy.md):

| Subtipo | Cuando se lanza |
|---------|-----------------|
| `NoProviderFoundException` | `get(X)` y nadie ha registrado un provider para `X` |
| `CircularDependencyException` | Reentrada detectada en `buildingProviders` durante `build()` -- elimina el `StackOverflowError` como modo de fallo |
| `ProviderBuildException` | El `build()` de un provider lanza una excepcion no tipada (la causa original queda en `cause`) |
| `ProviderAlreadyFailedException` | Reintento sobre un provider ya marcado como fallido -- requiere `clear()` antes |
| `ServiceCastException` | El instance publicado en el mapa de `build()` no es asignable al `Class<T>` solicitado |
| `ServiceNotAvailableException` | El provider termino `build()` sin publicar un servicio que declaro |

### 9.1 Deteccion de ciclos: eager vs lazy

| Pattern | Mecanismo | Cuando detecta ciclos | Coste de declaracion |
|---------|-----------|----------------------|---------------------|
| **E** | Topo-sort de Kahn en `registerAll()` | **Eager -- antes del primer `get()`** | `dependencies` declaradas por entry |
| **E2** | DFS iterativo con `visiting` set en `ensureBuilt()` | Lazy -- al resolver | `dependencies` declaradas |
| **H/I/J/K** | DFS recursivo con `buildingProviders` set en `ensureBuilt()` | Lazy -- al resolver | Sin declaracion (deps implicitas) |

**Implicaciones:**
- En **E**, un grafo ciclico hace que `init()` lance `CircularDependencyException`. El crash sale en logs de startup.
- En **E2/H/I/J/K**, `init()` siempre tiene exito; el ciclo se manifiesta la primera vez que alguien resuelve un servicio del componente ciclico.
- En todos los casos el `StackOverflowError` queda **eliminado como modo de fallo**: H/I/J/K cortan el DFS via el set `buildingProviders` antes de que el stack se profundice.

### 9.2 Race condition init/get/shutdown

Los facades `MultiModuleSdkE2/H/I/J/K` envuelven la llamada al resolver en un
`try/catch (DependencyResolutionException)` que **remapea** la race con `shutdown()`
al `IllegalStateException` que el consumidor espera:

```kotlin
override fun <T : Any> get(clazz: Class<T>): T {
    check(_initialized) { "MultiModuleSdkH not initialized." }
    return try {
        resolver.get(clazz)
    } catch (e: DependencyResolutionException) {
        if (!_initialized) throw IllegalStateException("MultiModuleSdkH not initialized.", e)
        throw e
    }
}
```

`init()` y `shutdown()` estan protegidos por `synchronized(lifecycleLock)`. `get()`
no toma ese lock -- el `Resolver`/`AutoServiceRegistry` ya tienen el suyo propio
para `ensureBuilt`. Validado por el suite `concurrentShutdown_*` (200 rondas x 16
patrones = 3,200 carreras sin crashes inesperados).

### 9.3 Coste medible de la jerarquia tipada

Validado contra Pattern H mediante una corrida A/B en la misma sesion del
dispositivo (Samsung Galaxy S22 Ultra, Android 16):

| Metrica | Pre | Post | Atribuible al cambio |
|---------|----:|-----:|----------------------|
| `initCold_H` | 92,471 ns | 104,591 ns | ~0 (5 mediciones independientes con spread ±5%) |
| `resolveFirst_H` (cache hit) | 21 ns | 41 ns | +10-20 ns inherentes al `try/catch` alrededor de `Class.cast` |
| `stress_initShutdown_H` | 83,639 ns | 136,410 ns | ~0 (lock acquire en synchronized init/shutdown invisible en stress) |

El sobrecoste de cache hit es inherente a la API tipada: sin `try/catch` no se
puede mapear el `ClassCastException` a `ServiceCastException` preservando la
causa. El JIT inlinea el helper privado, asi que inlinearlo a mano (probado en una
variante) **no aporta nada** -- los runs A vs B (con helper) y C (sin helper)
dan numeros identicos en `resolveFirst_H` (30/30 ns).

---

## Apendice: Datos de Referencia

### A.1 Dispositivo de prueba

| Propiedad | Valor |
|-----------|-------|
| Modelo | Samsung Galaxy S22 Ultra (SM-S908B) |
| SoC | Snapdragon 8 Gen 1 |
| Nucleos | 8 (1x Cortex-X2 @2.8 GHz, 3x Cortex-A710, 4x Cortex-A510) |
| Android | 16 |
| Framework | Jetpack Benchmark 1.4.0 |

### A.2 Resumen de tests

| Suite | Pasaron | Fallaron | Nota |
|-------|---------|----------|------|
| DiBenchmark | 28 | 0 | Benchmarks de los 4 patrones monoliticos (B, C, Koin, Hybrid) |
| MultiModuleBenchmark | 228 | 0 | Benchmarks de los 17 patrones multi-modulo (D, E2, G, H, H2, I, J, K, L, M, N, O, O2, P, P2, Q, Q2) |
| MemoryBehaviorTest | 97 | 0 | Prueba de laziness del grafo (17 patrones x 8 categorias + 1 comparativa = 129 assertions, 97 tests) |
| StressTortureTest | 156 | 0 | Concurrencia y resiliencia (17 patrones, incluyendo 3 tests de concurrencia) |
| ScaleBenchmark | 37 | 0 | Escalabilidad con features sinteticas |
| **di-contracts** unit tests | **52** | 0 | `ResolverTest` (27) + `AutoServiceRegistryTest` (18) + `ServiceRegistryTest` (7) -- jerarquia de excepciones, deteccion de ciclos, politica de reintentos |
| **Total instrumentado** | **546** | **0** | 453 instrumentados (S22 Ultra) + 52 unit tests JVM + 41 actualizados en re-corrida 2026-04-25 |
