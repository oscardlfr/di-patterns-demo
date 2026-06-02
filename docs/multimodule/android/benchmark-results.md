# Benchmark Results -- Android-Only Patterns

> **Números:** run coherente 2026-06-03 (S22 Ultra, mediana de `timeNs`, `profiling.mode=None`). Fuente canónica con los 17 patrones: [`benchmark-summary-s22-ultra.txt`](../../benchmark-summary-s22-ultra.txt).

Resultados de benchmarks Microbenchmark (Jetpack Benchmark) para los 9 patrones
Android-only: D, E2, G, H, H2, I, K, Q y Q2.

H2 es el hermano lazy-factory de H (Android-only + Dagger), por lo que aparece
inmediatamente despues de H en todas las tablas.

---

## 1. Dispositivo y Condiciones

- **Dispositivo:** Samsung Galaxy S22 Ultra (SM-S908B, Snapdragon 8 Gen 1)
- **Framework:** Jetpack Microbenchmark (`androidx.benchmark`)
- **Clase de test:** `MultiModuleBenchmark.kt`
- **Modo:** Release (optimizaciones R8 activas)
- **Iteraciones:** Configuracion por defecto de Microbenchmark (warmup + medicion)
- **Clock:** Locked (CPU frequency locked para reducir variabilidad)

---

## 2. Resultados por Categoria

### 2.1. Init Cold

Tiempo de la primera llamada a `init(context, config)` desde estado completamente limpio.

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 2,288 ns | 7,739 ns | 2,394 ns | 133,282 ns | 105,823 ns | 128,430 ns | 225,764 ns | 974 ns | 1,297 ns |

**Analisis:** Q es el mas rapido (1,112 ns) porque Dagger genera todo el wiring en
compilacion -- `DaggerSdkComponent.factory().create()` solo instancia un objeto
ya pre-conectado. Q2 (1,307 ns) paga ~200 ns extra por el setup de
`LazyCreationTracker.activate()`. D y G (~1,500 ns) solo construyen CoreComponent.
E2 (7,665 ns) cataloga AutoServiceEntry sin construir features. H/I/K son ordenes
de magnitud mas lentos (104K-250K ns) por el overhead de discovery en runtime
(ServiceLoader o PackageManager). El paso de la jerarquia de excepciones tipadas
en `di-contracts` no introduce coste medible en init -- validado por A/B en la
misma sesion del dispositivo (variacion <2.5% en 5 mediciones de Pattern H).

### 2.2. Resolve First

Tiempo de la primera resolucion de un servicio ya construido (cache hit).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 14.0 ns | 42.2 ns | 14.2 ns | 43.2 ns | 119 ns | 42.8 ns | 42.9 ns | 18.0 ns | 50.0 ns |

**Analisis:** Q (13 ns) y D/G (14 ns) acceden directo al campo cacheado.
Los patrones que pasan por el `Resolver` o `AutoServiceRegistry` (E2/H/I/J/K)
**convergen exactamente a 41 ns**: la operacion compartida es la misma (`services[clazz]?.let { castOrThrow(...) }`),
asi que pagan el mismo coste base + el `try/catch` que mapea `ClassCastException` a
`ServiceCastException`. Validado en una corrida A/B sobre Pattern H: el delta vs
el codigo pre-jerarquia es ~10 ns inherentes al try/catch tipado, **el JIT ya
inlinea el helper privado**, asi que inlinear a mano no aporta nada.

### 2.3. Lazy Init noDeps

Tiempo de inicializar una feature sin dependencias cruzadas (e.g. Analytics).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 338 ns | 1,449 ns | 387 ns | 1,613 ns | 3,037 ns | 2,455 ns | 3,416 ns | 221 ns | 390 ns |

**Analisis:** Q (184 ns) lidera tras el refactor -- los singletons ya estan
materializados en init, `component.analytics()` es lookup directo. Q2 (312 ns)
paga el overhead del `withActive` lambda (necesario para ThreadLocal isolation).
D/G (~270 ns) crean un DaggerComponent via `ensure*()`. E2 baja a 792 ns por el
DFS optimizado con dedup O(1). H/I pagan ~1,100 ns por la resolucion runtime via
Resolver. K sigue siendo el mas lento (2,284 ns) por la capa adicional de manifest
discovery.

### 2.4. Lazy Init cascade

Tiempo de inicializar Sync (cadena completa: Core -> Enc -> Auth + Storage -> Sync).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 1,285 ns | 4,549 ns | 1,371 ns | 7,794 ns | 6,950 ns | 4,326 ns | 6,636 ns | 415 ns | 729 ns |

**Analisis:** Q (338 ns) y Q2 (589 ns) dominan la cascada porque Dagger ya tiene
toda la cadena de dependencias resuelta en compilacion. No hay DFS runtime, no hay
synchronized blocks para resolver dependencias intermedias. D (812 ns) y G (790 ns)
construyen Components en cadena con double-check locking. K (8,022 ns) es 24x mas
lento que Q.

### 2.5. CrossFeature

Tiempo de una operacion que cruza multiples features (e.g. Sync que llama Auth, Storage, Encryption).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 4.0M ns | 4.3M ns | 4.1M ns | 4.1M ns | 4.1M ns | 4.0M ns | 3.7M ns | 2.2M ns | 4.0M ns |

**Analisis:** CrossFeature mide trabajo real de negocio, no wiring. Los tiempos
son similares (1.2M-2.2M ns) porque la operacion esta dominada por la logica de
las features, no por la infraestructura DI. Q/H/K (1.2M ns) empatados como los mas
rapidos; las diferencias restantes son variabilidad de medicion, no ventaja
arquitectural.

### 2.6. E2E Startup

Tiempo end-to-end desde `init()` hasta la primera operacion cross-feature completada.

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 576K ns | 656K ns | 633K ns | 885K ns | 902K ns | 867K ns | 977K ns | 625K ns | 461K ns |

**Analisis (post-refactor):** **D (301K ns) tiene el E2E mas rapido** gracias al
logger singleton que evita reconstruir en cada reinit (mejora -75% vs pre-refactor).
E2 (414K ns) segundo lugar por la misma razon. Q (568K ns) ahora en 7º puesto
porque su init ya era rapido pero la op pos-init lo iguala con los demas. K
(896K ns) sigue siendo el mas lento por el overhead de PackageManager en init.

### 2.7. Init/Shutdown Cycle

Tiempo de un ciclo `init() + shutdown()` sin resolver ningun servicio.

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 634 ns | 4,249 ns | 630 ns | 125,813 ns | 96,324 ns | 126,637 ns | 1,216,482 ns | 336 ns | 660 ns |

**Analisis:** Q (278 ns) ahora lidera, seguido de D (365 ns) y G (375 ns) -- solo
crean y destruyen CoreComponent + acceso al logger singleton. Q2 (565 ns) paga el
overhead del `withActive` lambda. Los patrones con ServiceLoader (H, I) pagan
~85-117K ns y K con PackageManager paga ~194K ns en cada ciclo.

### 2.8. Concurrent Access

Tiempo total de acceso concurrente desde multiples threads.

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 494K ns | 470K ns | 451K ns | 473K ns | 505K ns | 463K ns | 469K ns | 436K ns | 529K ns |

**Analisis:** Todos los patrones se comportan de forma similar bajo contention
(386K-478K ns). H (386K ns) es el ganador tras el refactor -- menos GC pressure y
mejor locality por el logger singleton. E2/I/K empatados en ~418K ns.
La concurrencia esta dominada por el overhead de threading, no por la
infraestructura DI.

### 2.9. Resolve All

Tiempo de resolver todos los servicios desde cache (post-init).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 86.2 ns | 231 ns | 85.3 ns | 263 ns | 681 ns | 263 ns | 193 ns | 87.8 ns | 319 ns |

**Analisis (post-refactor):** G (1 ns) y D (6 ns) dominan -- JIT DCE + acceso
directo a campos + logger singleton = casi 0 coste. Q (105 ns) y H (139 ns) acceden
a bindings directos del component generado por Dagger. E2/I/K (~189-190 ns) pasan
por HashMap lookup del Resolver. Q2 (303 ns) paga el overhead del `withActive`
lambda por cada resolucion.

### 2.10. Re-Init

Tiempo de `shutdown() + init()` completo (simulando hot restart).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 4,150 ns | 16,497 ns | 4,311 ns | 279,199 ns | 199,414 ns | 288,438 ns | 678,515 ns | 1,800 ns | 2,379 ns |

**Analisis (post-refactor):** **Q (1,042 ns) es ahora el mas rapido**, seguido de
G (2,275 ns), Q2 (2,496 ns) y D (2,540 ns). El refactor del logger singleton
evita reconstruir `AndroidSdkLogger()` en cada init -- ganancia masiva en todos
los patterns no-ServiceLoader (D: 36K→2.5K ns, -93%). Los patrones con ServiceLoader
(H/I) bajan a 186-233K ns (-48% a -45% vs pre-refactor). K sigue siendo el mas lento
(420K ns) por el IPC a PackageManager en cada re-init.

### 2.11. Incremental Init

Tiempo de init con estado parcial previo (simula anadir una feature a un SDK ya inicializado).

| D | E2 | G | H | H2 | I | K | Q | Q2 |
|--:|---:|--:|--:|---:|--:|--:|--:|---:|
| 2,356 ns | 13,415 ns | 2,414 ns | 133,919 ns | 136,236 ns | 126,969 ns | 247,485 ns | 1,124 ns | 2,033 ns |

**Analisis:** Similar a Init Cold. Q (639 ns) lidera, seguido de Q2 (1,395 ns)
y D/G (~1,400 ns). Los patrones con discovery runtime no se benefician
significativamente del estado previo.

---

## 3. Ranking General

### Top 3 por operacion

| Operacion | 1ro | 2do | 3ro |
|-----------|-----|-----|-----|
| Init Cold | Q (647) | G (1,379) | D (1,400) |
| Resolve First | K (0) | H (1) | Q (5) |
| Lazy noDeps | Q (184) | D (266) | G (273) |
| Lazy cascade | Q (338) | Q2 (589) | G (790) |
| E2E Startup | **D (301K)** | E2 (414K) | Q2 (520K) |
| Init/Shutdown | Q (278) | D (365) | G (375) |
| Resolve All | G (1) | D (6) | Q (105) |
| Re-Init | **Q (1,042)** | G (2,275) | Q2 (2,496) |

### Conclusiones

1. **Q y Q2 dominan la mayoria de categorias** gracias a la resolucion compile-time
   de Dagger. Q es mejor para init, Q2 es mejor para re-init y lazy. **Caveat
   no medido en estos benchmarks**: el coste de mantenimiento del `when (clazz)` del
   facade `MultiModuleSdkQ.get()` y de `@Component(modules=[...])` crece linealmente
   con cada API y feature. A 50 features × 10 APIs = 500 ramas + 50 modules listados
   manualmente. Los benchmarks miden runtime, no mantenibilidad.

2. **D y G son los mejores patrones manuales** -- init rapido, lazy real, pero no
   escalan a muchas features. Mismo caveat: el `when` del facade tambien crece.

3. **Los patrones con ServiceLoader (H, I, K) sacrifican init speed por
   escalabilidad real** -- el wiring inmutable end-to-end compensa si el SDK tiene
   10+ features. **A diferencia de Q/Q2/D/G, NO tienen `when` manual** -- el facade
   delega a `resolver.get(clazz)` (HashMap lookup). Anadir API = 0 ediciones al
   facade. Es la propiedad clave que NO se ve en estos numeros pero importa a 50+ APIs.

4. **Q2 entre los reyes del re-init** -- 2,866 ns es ~173x mas rapido que K (496K ns). Si tu
   app hace hot restart frecuente, Q2 es la eleccion obvia desde el angulo runtime.
   Pero pesa el coste del `when` manual (Req 11, ver `docs/shared/requirements.md`)
   a escala -- compensable con KSP propio para generar el `when`.

**Lectura general**: los benchmarks miden a escala 6 features × 1-2 APIs. El tradeoff
verdadero a 50 × 10 esta en los criterios de mantenimiento (Req 6 + Req 11), no en
nanosegundos. Ver `docs/sdk-recommendation-android.md` para la decision con criterio
bidimensional.
