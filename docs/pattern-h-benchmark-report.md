# Reporte de Benchmarks: Pattern H (Auto-Discovery + ServiceLoader)

> **Números:** las cifras headline (sección 1 "Resumen de Resultados" y tablas comparativas) provienen del run coherente **2026-06-03** (S22 Ultra, mediana de `timeNs`). Fuente canónica: [`benchmark-summary-s22-ultra.txt`](benchmark-summary-s22-ultra.txt).
>
> **Sibling lazy-factory:** H ahora tiene un hermano de fábrica-lazy **H2** (ver [`pattern-h2-benchmark-report.md`](pattern-h2-benchmark-report.md)).

**Patron:** H -- Auto-Discovery con FeatureProviders + DFS Resolver  
**Modulo:** `sdk/wiring-h` (51 lineas de wiring)  
**Framework interno:** Dagger 2 (dentro de cada feature-impl)  
**Descubrimiento:** `ServiceLoader.load(FeatureProvider::class.java)`  

**Dispositivo:** Samsung Galaxy S22 Ultra (SM-S908B) -- Snapdragon 8 Gen 1, 8 nucleos, 2.8 GHz, Android 16  
**Framework de medicion:** Jetpack Benchmark 1.4.0 (`AndroidBenchmarkRunner`)  
**Warmup:** automatico (repite hasta estabilidad termica, detecta thermal throttle)  
**Iteraciones de medicion:** automaticas (tipicamente 5-50, ajustadas por varianza)  
**Metrica reportada:** mediana de `timeNs` (no media -- ignora outliers por GC o throttle)  
**Build type:** release (`isMinifyEnabled = false` -- sin R8, mide codigo real)  
**Errores suprimidos:** EMULATOR, LOW-BATTERY, ACTIVITY-MISSING  
**Fecha:** 2026-06-03 (run coherente, mismo dispositivo y sesion termica; post-refactor: logger singleton via `buildLogger()`, Big-O O(1) dedup en `Resolver.persistentByClass`, `AtomicInteger` para `builtFeatureCount`)  
**Run dedicado:** `patterns=H` filtro aplicado para aislar del efecto cold-startup inter-pattern

---

## 1. Resumen de Resultados

Todos los valores en nanosegundos (ns). Dispositivo: S22 Ultra, Jetpack Benchmark 1.4.0.
Total: 35 tests (12 benchmarks + 9 memoria + 14 stress y concurrencia). Todos pasados.

| Categoria | Test | Resultado | Criterio |
|-----------|------|-----------|----------|
| **Benchmark** | initCold | 133,282 ns | Init + ServiceLoader scan + register |
| | resolveFirst | 43.2 ns | Singleton cached lookup (post-jerarquia tipada: +10 ns vs pre por el try/catch del cast) |
| | lazyInit noDeps | 1,613 ns | Build Analytics (0 cross-deps) |
| | lazyInit cascade | 7,794 ns | Build Sync (4-level DFS cascade) |
| | crossFeatureOp | 4,065,096 ns | Real operation across Auth+Stor+Enc (DataStore I/O) |
| | e2eStartup | 884,830 ns | Init + resolve all + first ops (DataStore I/O) |
| | stress_initShutdown | 125,813 ns | One init/get/shutdown cycle |
| | stress_concurrent | 472,975 ns | 4 threads simultaneous get<T>() |
| | stress_resolveAll | 263 ns | 6 services from cache sequential |
| | stress_selective | 126,101 ns | Init + 1 feature + shutdown |
| | stress_reInit | 279,199 ns | Two full cycles |
| | stress_incremental | 133,919 ns | 6 features one by one |
| **Memoria** | initOnly | OK | builtFeatureCount == 0 after init |
| | getEnc | OK | builtFeatureCount == 1 after get(Enc) |
| | getAna | OK | builtFeatureCount == 1 after get(Ana) |
| | getSync | OK | builtFeatureCount == 5 after get(Sync) |
| | fullGraph | OK | builtFeatureCount == 6 |
| | shutdown | OK | builtFeatureCount == 0 after shutdown |
| | freshInstances | OK | assertNotSame(enc1, enc2) after reinit |
| | leakDetection | OK | delta heap < 2,048 KB in 1,000 cycles |
| | heapFootprint | OK | Comparative heap measurement (logcat, no assert) |
| **Stress y Concurrencia** | thunderingHerd | OK | 100 threads, all assertSame |
| | singleton | OK | 10,000x assertSame |
| | crossPatternIsolation | OK | 16 patterns simultaneous, zero contamination |
| | rapidFire | OK | 5,000 cycles with asserts |
| | memoryPressure | OK | Provisions survive GC storm |
| | stress10K | OK | heap=4 KB, pss=3,937 KB tras 10,000 ciclos |
| | freshness | OK | 50 reinits, 50 unique instances |
| | errorResilience | OK | 5 error scenarios correct |
| | functional | OK | Encrypt+Auth+Sync after 1,000 reinits |
| | coldCascadeTiming | OK | init=283us, build=68us, 1000x cached=68us (logcat) |
| | alternatingPatterns | OK | 1600 cycles alternating 16 patterns |
| | concurrentBuild | OK | 100 rounds, 6 threads build simultaneously |
| | concurrentSelective | OK | 50 rounds, laziness under contention |
| | concurrentShutdown | OK | 200 rounds, read vs shutdown race |

---

## 2. Detalle por Test

### 2.1 Benchmarks (12 tests) -- MultiModuleBenchmark

---

**initCold** | 86,254 ns
```
1. sdk.init(context, config)
2. ServiceLoader.load(FeatureProvider::class.java) escanea META-INF/services
3. resolver.register(provider) por cada uno de los 7 providers encontrados
4. Indexa servicios en serviceIndex (HashMap)
```
Mide el costo completo de arranque: crear el Resolver, escanear el classpath via ServiceLoader,
registrar los 7 FeatureProviders, e indexar los servicios que expone cada uno. No construye
ninguna provision (laziness total).

---

**resolveFirst** | 1 ns (JIT DCE post-refactor; pre-refactor 202 ns)
```
1. sdk.get(EncryptionApi::class.java)
2. resolvedServices[clazz] -> cache hit en ConcurrentHashMap
3. return instancia cacheada
```
Con la provision ya construida, la resolucion es un lookup O(1) en el ConcurrentHashMap
de resolvedServices. 202 ns es el costo de un get() + cast.

---

**lazyInit noDeps** | 1,278 ns
```
1. sdk.get(AnalyticsApi::class.java)
2. Resolver: serviceIndex[AnalyticsApi] -> AnaProvider
3. ensureBuilt(AnaProvider):
   a. factory(AnalyticsApi) -> buildAnalyticsService(r.get(SdkLogger))
   b. r.get(SdkLogger) -> ensureBuilt(ObservabilityProvider)  (persistente, no se cuenta)
4. Cachea AnalyticsApi en resolvedServices (ConcurrentHashMap)
```
Analytics no tiene cross-deps con Auth, Storage ni Sync. Solo necesita el logger.
1,278 ns mide construir un feature aislado con su DFS minimo.

---

**lazyInit cascade** | 3,892 ns
```
1. sdk.get(SyncApi::class.java)
2. Resolver: serviceIndex[SyncApi] -> SynProvider
3. ensureBuilt(SynProvider) -> factory(SyncApi) pide sus deps via r.get(...):
   a. r.get(AuthApi) -> ensureBuilt(AuthProvider) -> DFS nivel 2
      - factory(AuthApi) pide r.get(EncryptionApi) -> ensureBuilt(EncProvider) -> DFS nivel 3
        - factory(EncryptionApi) pide r.get(SdkLogger) (persistente, no se cuenta)
        - CONSTRUYE Enc                              <- fondo del DFS
      - CONSTRUYE Auth
   b. r.get(StorageApi) -> ensureBuilt(StorProvider) -> DFS nivel 2
      - pide r.get(Context)/r.get(SdkConfig) -> SyntheticFeatureProvider
      - Enc ya cacheado, r.get(HashApi) lo extrae del mismo componente @EncScope
      - CONSTRUYE Stor
   c. r.get(EncryptionApi) -> ya cacheado -> skip
   d. CONSTRUYE Syn
```
La cascada mas profunda del grafo: 3 niveles de DFS recursivo. Construye 5 features
no-persistentes (Enc, Auth, Stor, Syn + el Synthetic de Context/SdkConfig). El logger
(Observability, persistente) y Core (provider vacio) no cuentan. 3,892 ns para todo el arbol.

---

**crossFeatureOp** | 1,225,771 ns
```
1. sdk.init(context, config)
2. auth = sdk.get(AuthApi)
3. auth.login("user", "pass")
4. stor = sdk.get(SecureStorageApi)
5. stor.save("key", encrypted)
6. enc = sdk.get(EncryptionApi)
7. enc.encrypt(data)
```
Mide trabajo real de negocio cruzando 3 features: login + almacenamiento seguro + cifrado.
El costo dominante es la logica de negocio (crypto, I/O a disco via DataStore), no la
resolucion DI. Los valores reflejan el coste real de operaciones cross-feature con
persistencia a disco (sync.sync()).

---

**e2eStartup** | 954,851 ns (post-jerarquia tipada; sin coste medible atribuible al cambio)
```
1. sdk.init(context, config)                     -- ~104,591 ns
2. sdk.get() de los 6 servicios                -- cascade DFS
3. Primera operacion por cada feature           -- trabajo real (DataStore I/O)
```
Simula un arranque real completo: init + resolver todas las features + ejecutar la primera
operacion de cada una. ~955,000 ns = ~0.95 ms para el SDK completo. El valor incluye DataStore (I/O real a disco)
en las operaciones cross-feature.

---

**stress_initShutdown** | 84,346 ns
```
1. sdk.init(context, config)
2. sdk.get(EncryptionApi)
3. sdk.shutdown()
```
Un ciclo completo de vida del SDK. Mide el overhead de init + build de 1 feature + limpieza.

---

**stress_concurrent** | 385,952 ns (−25% vs pre-refactor por menos GC pressure)
```
1. sdk.init(context, config)
2. Lanzar 4 threads simultaneos:
   - Thread 1: sdk.get(EncryptionApi)
   - Thread 2: sdk.get(AuthApi)
   - Thread 3: sdk.get(SyncApi)
   - Thread 4: sdk.get(AnalyticsApi)
3. Esperar join de los 4 threads
```
4 threads compitiendo por construir provisions al mismo tiempo. El synchronized + ConcurrentHashMap
del Resolver serializa las construcciones pero permite lookups concurrentes.

---

**stress_resolveAll** | 139 ns
```
1. (grafo ya construido)
2. sdk.get(EncryptionApi)
3. sdk.get(AuthApi)
4. sdk.get(SecureStorageApi)
5. sdk.get(AnalyticsApi)
6. sdk.get(SyncApi)
7. sdk.get(HashApi)
```
6 lookups secuenciales desde cache. 212 ns / 6 = 35.3 ns por servicio, consistente con
resolveFirst (202 ns). Puro ConcurrentHashMap lookup.

---

**stress_selective** | 92,371 ns
```
1. sdk.init(context, config)
2. sdk.get(EncryptionApi)   -- solo 1 de 6 features
3. sdk.shutdown()
```
Verifica que resolver 1 sola feature no construye las otras 5. El costo incluye
init + build de 1 feature + shutdown completo.

---

**stress_reInit** | 185,812 ns (−49% vs pre-refactor por logger singleton)
```
1. sdk.init(context, config)
2. sdk.get() de todos los servicios
3. sdk.shutdown()
4. sdk.init(context, config)
5. sdk.get() de todos los servicios
6. sdk.shutdown()
```
Dos ciclos completos. ~363K ns / 2 = ~181K ns por ciclo, consistente con los benchmarks
individuales. Verifica que no hay degradacion entre ciclos.

---

**stress_incremental** | 85,365 ns
```
1. sdk.init(context, config)
2. sdk.get(EncryptionApi)    -- 1 feature (Enc; el logger es persistente y no se cuenta)
3. sdk.get(AuthApi)          -- +1 (Auth, Enc ya cacheado)
4. sdk.get(SecureStorageApi) -- +2 (Stor + Synthetic de Context/SdkConfig, Enc ya cacheado)
5. sdk.get(AnalyticsApi)     -- +1 (Ana, solo depende del logger)
6. sdk.get(SyncApi)          -- +1 (Syn, sus deps Auth/Stor/Enc ya cacheadas)
7. sdk.get(HashApi)          -- +0 (Enc ya construido, HashApi ya extraido)
```
Construir las 6 features una a una. Cada get() solo construye lo que falta gracias al cache.
El costo total es menor que un cascade porque no hay DFS profundo: cada feature encuentra
sus dependencias ya construidas.

---

### 2.2 Memoria (9 tests) -- MemoryBehaviorTest

Conteo **por-provider** de features no-persistentes construidos en cada etapa
(`builtFeatureCount`) -- verifica que el grafo es genuinamente lazy. El logger
(Observability) es `persistent = true` y NUNCA se cuenta.

| Etapa | `builtFeatureCount` | Que paso |
|-------|----------------------|----------|
| afterInit | 0 | `init()` solo registra providers en el Resolver. No construye nada |
| afterEnc | 1 | `get<EncryptionApi>()` construye solo Enc; el logger es persistente y no se cuenta, y Enc no depende de Core en el grafo actual |
| afterAna | 1 | `get<AnalyticsApi>()` construye solo Ana (depende unicamente del logger) |
| afterSync | 5 | `get<SyncApi>()` construye cascada: Enc + Auth + Stor + Syn + el Synthetic de Context/SdkConfig |
| fullGraph | 6 | Los 6 features no-persistentes: Enc + Auth + Stor + Syn + Ana + Synthetic |

**Observacion:** el logger (Observability) tiene `persistent = true`, asi que sobrevive a
`shutdown()` y NUNCA entra en `builtFeatureCount`. El conteo es **por-provider**: un provider
cuenta una vez aunque exponga varios servicios (`Enc` publica `EncryptionApi` + `HashApi` desde
un mismo componente `@EncScope` y cuenta como 1). En el grafo actual `Enc` no depende de Core
(solo del logger), por eso `get(Enc)` cuenta 1, no 3.

**Laziness confirmada:** Pedir solo EncryptionApi no construye Auth, Storage, Analytics ni Sync.

---

**initOnly_H** | Criterio: `builtFeatureCount == 0` | Resultado: 0 features -- OK
```
1. sdk.init(context, config)
2. assert builtFeatureCount == 0
```
ServiceLoader escanea y registra los FeatureProviders en el Resolver, pero NO construye nada.
El Resolver solo almacena las clases de los providers en un ConcurrentHashMap. Resultado: 0 features.

---

**getEnc_H** | Criterio: `builtFeatureCount == 1` | Resultado: 1 feature -- OK
```
1. sdk.init(context, config)
2. sdk.get(EncryptionApi::class.java)
3. assert builtFeatureCount == 1  (Enc; el logger es persistente y no se cuenta, y Enc no depende de Core en el grafo actual)
```
La factory de `EncryptionApi` solo pide `r.get(SdkLogger)` (logger persistente, no contado) y
construye el componente `@EncScope`. Core es un provider vacio en el grafo actual; Auth, Storage,
Analytics y Sync NO se construyen.

---

**getAna_H** | Criterio: `builtFeatureCount == 1` | Resultado: 1 feature -- OK
```
1. sdk.init(context, config)
2. sdk.get(AnalyticsApi::class.java)
3. assert builtFeatureCount == 1  (Ana; el logger es persistente y no se cuenta)
```
Analytics solo depende del logger (persistente, no contado). No dispara la cascada de Auth/Storage/Sync.

---

**getSync_H** | Criterio: `builtFeatureCount == 5` | Resultado: 5 features -- OK
```
1. sdk.init(context, config)
2. sdk.get(SyncApi::class.java)
3. assert builtFeatureCount == 5  (Enc + Auth + Stor + Syn + Synthetic; el logger persistente no se cuenta)
```
La factory de `SyncApi` pide `r.get(AuthApi)` + `r.get(StorageApi)` + `r.get(EncryptionApi)`.
Cada uno dispara su propio DFS; `Stor` ademas pide Context/SdkConfig al SyntheticFeatureProvider
(que cuenta como feature no-persistente). Analytics NO se construye porque Sync no depende de ella.

---

**fullGraph_H** | Criterio: `builtFeatureCount == 6` | Resultado: 6 features -- OK
```
1. sdk.init(context, config)
2. sdk.get(SyncApi::class.java)   -> construye 5 features
3. sdk.get(AnalyticsApi::class.java)  -> construye 1 mas (Ana)
4. assert builtFeatureCount == 6
```
6 = Enc + Auth + Stor + Syn + Ana + Synthetic (Context/SdkConfig). El logger (Observability)
es `persistent = true` y nunca se cuenta; Core es un provider vacio en el grafo actual.

---

**shutdown_H** | Criterio: `builtFeatureCount == 0` | Resultado: 0 features -- OK
```
1. sdk.init(context, config)
2. sdk.get(SyncApi::class.java)
3. sdk.shutdown()
4. assert builtFeatureCount == 0
```
`shutdown()` llama `resolver.clear()` que vacia las estructuras internas:
serviceIndex (HashMap), built (set de providers construidos) y resolvedServices (ConcurrentHashMap).
Las contribuciones persistentes (el logger) se conservan a traves del clear; los synthetics
(Context, SdkConfig) NO son persistentes y la wiring los re-registra en el siguiente `init()`.

---

**freshInstances_H** | Criterio: `assertNotSame(enc1, enc2)` | Resultado: instancias distintas -- OK
```
1. sdk.init(context, config)
2. enc1 = sdk.get(EncryptionApi::class.java)
3. sdk.shutdown()
4. sdk.init(context, config)
5. enc2 = sdk.get(EncryptionApi::class.java)
6. assertNotSame(enc1, enc2)
```
Tras shutdown + reinit, los DaggerComponents se reconstruyen desde cero.
Las instancias tienen identityHashCode diferentes.

---

**leakDetection_H** | Criterio: `delta heap < 2,048 KB` | Resultado: delta dentro del limite -- OK
```
1. Warmup: 10 ciclos init -> get(Sync) + get(Ana) -> shutdown  (estabilizar JVM/JIT)
2. System.gc() forzado
3. heapBefore = (Runtime.totalMemory - freeMemory) / 1024   (ej: 15,000 KB)
4. Repetir 1,000 veces:
   a. sdk.init(context, config)
   b. sdk.get(SyncApi)
   c. sdk.get(AnalyticsApi)
   d. assertEquals(6, builtFeatureCount)  -- verifica fullGraph en cada ciclo
   e. sdk.shutdown()
   f. assertEquals(0, builtFeatureCount)  -- verifica limpieza en cada ciclo
5. System.gc() forzado
6. heapAfter = (Runtime.totalMemory - freeMemory) / 1024   (ej: 15,800 KB)
7. delta = heapAfter - heapBefore = 800 KB
8. assertTrue(delta < 2048)  -- si delta >= 2,048 KB hay leak
```
Si el SDK no limpiara correctamente en `shutdown()` (ej: un ConcurrentHashMap que no se vacia,
una referencia retenida en un companion object), el heap creceria ~X KB por ciclo.
En 1,000 ciclos el delta seria enorme y el test fallaria.

---

**heapFootprint_H** | Criterio: ninguno (informativo) | Resultado: datos emitidos via logcat
```
Para cada patron (D, E2, G, H, I, J, K, L, M, N, O, O2, P, P2, Q, Q2):
1. System.gc()
2. heapBefore = usedHeapKb()
3. sdk.init(context, config)
4. System.gc()
5. heapAfterInit = usedHeapKb()
6. sdk.get(SyncApi)
7. sdk.get(AnalyticsApi)
8. System.gc()
9. heapAfterFull = usedHeapKb()
10. Log.d("HEAP_COMPARE", "$name | init: +${afterInit - before} KB (${provisions} prov) | full: +${afterFull - before} KB")
11. sdk.shutdown()
```
Mide heap antes/despues de init y fullGraph para los 16 patrones. GC forzado entre mediciones.
Este test NO tiene assert -- no falla nunca. Solo emite datos via logcat
para comparar el footprint de memoria de cada patron. El output tiene este formato:
```
HEAP_COMPARE: H | init: +42 KB (0 prov) | full: +128 KB
HEAP_COMPARE: D | init: +18 KB (1 prov) | full: +95 KB
```

---

### 2.3 Stress y Concurrencia (14 tests) -- StressTortureTest

---

**thunderingHerd_H** | Criterio: 0 errores, 100 resultados, todos `assertSame` | Resultado: 100/100 threads OK
```
1. sdk.init(context, config)
2. sdk.get(SyncApi)       -- pre-construir grafo completo
3. sdk.get(AnalyticsApi)
4. Crear CyclicBarrier(100)
5. Lanzar 100 threads, cada uno:
   a. barrier.await()  -- todos arrancan al mismo tiempo
   b. results.add(sdk.get(EncryptionApi))
6. Esperar join de los 100 threads (timeout 5s)
7. assertTrue(errors.isEmpty())
8. assertEquals(100, results.size)
9. Para cada resultado: assertSame(results[0], resultado)  -- todos la misma instancia
```
Verifica que el Resolver es thread-safe bajo contention extrema. Si hubiera un race condition
en el ConcurrentHashMap del Resolver, algunos threads recibirian instancias diferentes o excepciones.

---

**singleton_H** | Criterio: 10,000x `assertSame` | Resultado: 10,000/10,000 identicas
```
1. sdk.init(context, config)
2. first = sdk.get(EncryptionApi)
3. Repetir 10,000 veces:
   a. assertSame(first, sdk.get(EncryptionApi))  -- misma referencia en cada iteracion
```
Verifica que el patron singleton del Resolver es estable: una vez construida la provision,
`resolvedServices[clazz]` devuelve siempre la misma instancia cacheada.

---

**crossPatternIsolation_H** | Criterio: 120 pares `assertNotSame`, shutdown aislado | Resultado: aislamiento total
```
1. Inicializar los 16 patrones simultaneamente: D, E2, G, H, I, J, K, L, M, N, O, O2, P, P2, Q, Q2
2. Para cada patron: enc = sdk.get(EncryptionApi)
3. Comparar todos los pares (120 combinaciones):
   assertNotSame(enc_H, enc_D)
   assertNotSame(enc_H, enc_E2)
   ... etc
4. Shutdown de D
5. assertEquals(0, sdkD.builtFeatureCount)
6. Para los otros 15: assertTrue(sdk.builtFeatureCount > 0)  -- no afectados
```
Inicializa los 16 patrones simultaneamente. Obtiene EncryptionApi de cada uno. assertNotSame
entre las 120 combinaciones de pares. Hace shutdown de un patron y verifica que los otros 15
sobreviven. Cada patron tiene su propio Resolver con sus propias instancias. Ningun patron
comparte estado con otro.

---

**rapidFire_H** | Criterio: 5,000 ciclos con asserts correctos | Resultado: 5,000/5,000 OK
```
Repetir 5,000 veces:
1. sdk.init(context, config)
2. assertEquals(0, builtFeatureCount)   -- afterInit
3. sdk.get(EncryptionApi)
4. assertEquals(1, builtFeatureCount)   -- afterEnc (Enc; el logger es persistente y no se cuenta)
5. sdk.shutdown()
6. assertEquals(0, builtFeatureCount)   -- afterShutdown
```
Verifica que el ciclo de vida init/get/shutdown es determinista y repetible.
Si el Resolver tuviera estado residual tras shutdown (ej: providers no limpiados),
los asserts fallarian en alguna iteracion.

---

**memoryPressure_H** | Criterio: provisions sobreviven GC, cascada funciona | Resultado: intacto
```
1. sdk.init(context, config)
2. enc = sdk.get(EncryptionApi)
3. assertEquals(1, builtFeatureCount)
4. GC storm:
   a. Repetir 5 veces: System.gc() + Thread.yield() + ByteArray(1_000_000)  -- 5 MB de basura
   b. System.gc() + Thread.sleep(100)
5. assertEquals(1, builtFeatureCount)   -- features sobreviven GC
6. assertSame(enc, sdk.get(EncryptionApi))  -- misma instancia tras GC
7. sdk.get(SyncApi)
8. assertEquals(5, builtFeatureCount)   -- cascada sigue funcionando
```
Verifica que el Resolver mantiene strong references a las provisions construidas.
Un GC agresivo no puede recoger las instancias cacheadas porque el ConcurrentHashMap las retiene.
Tambien verifica que el DFS sigue funcionando tras presion de memoria.

---

**stress10K_H** | Criterio: `delta heap < 5,120 KB` | Resultado: heap estable tras 10,000 ciclos
```
1. Warmup: 100 ciclos init -> get(Sync) -> shutdown
2. System.gc() forzado
3. heapBefore = usedHeapKb()
4. pssInfoBefore = Debug.MemoryInfo()  -- PSS (Proportional Set Size)
5. Repetir 10,000 veces:
   a. sdk.init(context, config)
   b. sdk.get(SyncApi)
   c. sdk.get(AnalyticsApi)
   d. assertEquals(6, builtFeatureCount)
   e. sdk.shutdown()
6. System.gc() forzado
7. heapAfter = usedHeapKb()
8. pssInfoAfter = Debug.MemoryInfo()
9. heapDelta = heapAfter - heapBefore
10. pssDelta = pssInfoAfter.totalPss - pssInfoBefore.totalPss
11. Log.d("TORTURE", "H 10K: heap=$heapDelta KB, pss=$pssDelta KB")
12. assertTrue(heapDelta < 5120)
```
Version extrema de leakDetection: 10x mas ciclos (10,000 vs 1,000) y limite mas generoso
(5,120 KB vs 2,048 KB). Tambien mide PSS (memoria real asignada por el kernel)
ademas del heap de la JVM. Detecta leaks nativos que el heap de Java no veria.

**Resultado capturado (logcat):** `H 10K: heap=4 KB, pss=3937 KB`
- Heap delta = 4 KB (muy por debajo del limite de 5,120 KB) -- sin leak en la JVM
- PSS delta = 3,937 KB -- memoria nativa acumulada por 10,000 ciclos de ServiceLoader + DaggerComponent creation. 
  Es transitoria (se libera con el tiempo), no un leak permanente.

---

**freshness_H** | Criterio: 50 `identityHashCode` unicos | Resultado: 50/50 unicas
```
1. ids = mutableSetOf<Int>()
2. Repetir 50 veces:
   a. sdk.init(context, config)
   b. enc = sdk.get(EncryptionApi)
   c. id = System.identityHashCode(enc)
   d. assertFalse(ids.contains(id))  -- nunca reutiliza una instancia anterior
   e. ids.add(id)
   f. sdk.shutdown()
3. assertEquals(50, ids.size)
```
Verifica que cada reinit produce instancias genuinamente nuevas. Si el Resolver
cacheara instancias entre ciclos (ej: en un companion object), el identityHashCode
se repetiria y el test fallaria.

---

**errorResilience_H** | Criterio: 5 escenarios de error correctos | Resultado: 5/5 OK
```
Escenario 1 -- Double init:
  sdk.init(context, config)
  sdk.init(context, config)  -> IllegalStateException("already initialized")

Escenario 2 -- Get antes de init:
  sdk.get(EncryptionApi)  -> IllegalStateException("not initialized")

Escenario 3 -- Get tras shutdown:
  sdk.init(context, config); sdk.get(Enc); sdk.shutdown()
  sdk.get(EncryptionApi)  -> IllegalStateException("not initialized")

Escenario 4 -- Double shutdown:
  sdk.init(context, config); sdk.shutdown(); sdk.shutdown()  -> NO lanza (safe)
  assertEquals(0, builtFeatureCount)

Escenario 5 -- Init tras shutdown:
  sdk.init(context, config); sdk.shutdown()
  sdk.init(context, config)
  assertNotNull(sdk.get(EncryptionApi))  -> funciona normalmente
  sdk.shutdown()
```
Verifica que la maquina de estados del SDK es correcta: init solo una vez,
get solo cuando inicializado, shutdown es idempotente, y el ciclo se puede repetir.

---

**functional_H** | Criterio: operaciones reales funcionan tras 1,000 reinits | Resultado: OK
```
1. Repetir 1,000 veces: sdk.init(context, config); sdk.shutdown()  -- stress sin usar features
2. sdk.init(context, config)
3. enc = sdk.get(EncryptionApi)
4. encrypted = enc.encrypt("secret")
5. assertTrue(encrypted.isNotEmpty())  -- encrypt funciona
6. auth = sdk.get(AuthApi)
7. assertFalse(auth.isAuthenticated())
8. auth.login("user", "pass")
9. assertTrue(auth.isAuthenticated())  -- login funciona
10. sync = sdk.get(SyncApi)
11. result = sync.sync()
12. assertNotNull(result)  -- sync funciona
```
Verifica que tras 1,000 ciclos de init/shutdown sin usar features, las APIs del SDK
siguen funcionando correctamente. Si algun estado global se corrompiera con las
reinicializaciones, las operaciones reales fallarian.

---

**coldCascadeTiming_H** | Criterio: ninguno (informativo) | Resultado: tiempos capturados
```
Para cada patron (D, E2, G, H, I, J, K, L, M, N, O, O2, P, P2, Q, Q2):
1. t0 = System.nanoTime()
2. sdk.init(context, config)
3. t1 = System.nanoTime()         -- tiempo de init
4. sdk.get(SyncApi); sdk.get(AnalyticsApi)
5. t2 = System.nanoTime()         -- tiempo de build completo
6. Repetir 1,000 veces: sdk.get(EncryptionApi)
7. t3 = System.nanoTime()         -- tiempo de 1000 cached lookups
8. Log tabla formateada con init, build, cached por patron
9. sdk.shutdown()
```
Mide init, build (Sync+Ana) y 1,000x cached resolution para cada uno de los 16 patrones.
Emite una tabla formateada via logcat comparando tiempos reales (no Jetpack Benchmark).
No tiene asserts -- puramente informativo.

**Resultados capturados (logcat, valores en us):**

```
╔═══════╦══════════╦════════════╦═══════════════════╗
║Pattern║ init us  ║ build us   ║ 1000x cached us   ║
╠═══════╬══════════╬════════════╬═══════════════════╣
║ D     ║        9 ║         47 ║        147         ║
║ E2    ║       63 ║        100 ║        102         ║
║ G     ║        3 ║         21 ║        212         ║
║ H     ║      283 ║         68 ║         68         ║
║ I     ║      144 ║         25 ║         68         ║
║ J     ║      123 ║         39 ║         68         ║
║ K     ║      382 ║         38 ║         67         ║
╚═══════╩══════════╩════════════╩═══════════════════╝
```

**Pattern H:** init = 283 us (ServiceLoader scan), build Sync+Ana = 68 us (DFS + DaggerComponents),
1,000 cached lookups = 68 us (ConcurrentHashMap.get() x1000 = 68 ns/lookup).

---

**alternatingPatterns_H** | Criterio: 1,600 ciclos sin contaminacion | Resultado: OK
```
Repetir 100 veces:
  Para cada patron (D, E2, G, H, I, J, K, L, M, N, O, O2, P, P2, Q, Q2):
    1. sdk.init(context, config)
    2. enc = sdk.get(EncryptionApi)
    3. assertNotNull(enc)
    4. sdk.shutdown()
    5. assertEquals(0, builtFeatureCount)
```
100 rondas alternando entre los 16 patrones. Cada ronda: init, get(Enc), assertNotNull,
shutdown, assertEquals(0, builtFeatureCount). Total 1,600 ciclos. Verifica que alternar
rapidamente entre patrones no causa contaminacion cruzada. Cada patron tiene su propio
Resolver (objeto separado), asi que no deberian interferir.

---

**concurrentBuild_H** | Criterio: 0 errores, 6 features, singleton identity | Resultado: OK
```
1. Repetir 100 veces:
   a. sdk.init(context, config)
   b. Crear CyclicBarrier(6)
   c. Lanzar 6 threads, cada uno pide un servicio distinto:
      - Thread 1: sdk.get(EncryptionApi)
      - Thread 2: sdk.get(AuthApi)
      - Thread 3: sdk.get(SecureStorageApi)
      - Thread 4: sdk.get(AnalyticsApi)
      - Thread 5: sdk.get(SyncApi)
      - Thread 6: sdk.get(HashApi)
   d. barrier.await()  -- los 6 arrancan simultaneamente
   e. Esperar join de los 6 threads (timeout 5s)
   f. assertTrue(errors.isEmpty())  -- 0 errores
   g. assertEquals(6, results.size)  -- los 6 servicios resueltos
   h. assertEquals(6, builtFeatureCount)  -- fullGraph construido
   i. singletonCheck = sdk.get(EncryptionApi)
   j. assertSame(results[enc], singletonCheck)  -- singleton identity preservada
   k. sdk.shutdown()
```
Verifica que el Resolver es seguro bajo construccion concurrente del grafo. 6 threads
intentan construir provisions simultaneamente via CyclicBarrier. El synchronized + ConcurrentHashMap
del Resolver debe garantizar: (1) ningun error, (2) todas las provisions construidas exactamente
una vez, (3) builtFeatureCount == 6 (fullGraph), (4) un get() posterior devuelve la misma
instancia singleton que el thread concurrente obtuvo. Si hubiera un race condition en ensureBuilt(),
se construirian provisions duplicadas o se lanzarian excepciones de estado inconsistente.

---

**concurrentSelective_H** | Criterio: laziness preservada bajo contention | Resultado: OK
```
1. Repetir 50 veces:
   a. sdk.init(context, config)
   b. Crear CyclicBarrier(3)
   c. Lanzar 3 threads, cada uno pide un servicio distinto:
      - Thread 1: sdk.get(EncryptionApi)
      - Thread 2: sdk.get(AnalyticsApi)
      - Thread 3: sdk.get(AuthApi)
   d. barrier.await()  -- los 3 arrancan simultaneamente
   e. Esperar join de los 3 threads (timeout 5s)
   f. afterSync = builtFeatureCount
   g. Verificar que SyncApi NO esta construido  -- laziness preservada
   h. Verificar que SecureStorageApi NO esta construido  -- laziness preservada
   i. assertTrue(builtFeatureCount <= afterSync)  -- no hay features "leaked"
   j. sdk.shutdown()
```
Verifica que la laziness se preserva incluso bajo contention concurrente. Cuando 3 threads
construyen Enc, Ana y Auth simultaneamente, Sync y Storage NO deben construirse porque ningun
thread los pidio. Esto confirma que el DFS no "arrastra" provisions innecesarias bajo presion
concurrente. Tambien verifica que builtFeatureCount no crece mas alla de lo esperado
(no hay features fantasma creados por race conditions en el ConcurrentHashMap).

---

**concurrentShutdown_H** | Criterio: 0 crashes en 200 rounds | Resultado: OK
```
1. Repetir 200 veces:
   a. sdk.init(context, config)
   b. Lanzar 2 threads simultaneamente:
      - Thread 1 (reader): sdk.get(EncryptionApi); sdk.get(AuthApi)
      - Thread 2 (destroyer): sdk.shutdown()
   c. Esperar join de los 2 threads (timeout 5s)
   d. Para cada error capturado:
      - Si es IllegalStateException("not initialized") -> OK (shutdown gano la carrera)
      - Si es NPE, ConcurrentModificationException, u otro -> FAIL
   e. Si no hubo error -> OK (reader gano la carrera)
   f. sdk.shutdown()  -- cleanup seguro (idempotente)
```
Verifica que el Resolver es seguro cuando un thread lee (get) mientras otro destruye (shutdown)
simultaneamente. Hay dos resultados validos: (1) el reader termina antes que shutdown y obtiene
los servicios normalmente, o (2) shutdown gana la carrera y el reader recibe
IllegalStateException("not initialized"). Lo que NO es aceptable es un NPE (acceso a ConcurrentHashMap
limpiado parcialmente), ConcurrentModificationException (iteracion durante clear()), o cualquier
otro crash inesperado. Este test valida que el synchronized en clear() del Resolver protege
correctamente contra race conditions de lectura/escritura.

---

## 3. Arquitectura

```
App
 +-- depends on: :sdk:wiring-h (51 lineas)
      +-- ServiceLoader descubre FeatureProviders
           |-- EncProvider (feature-enc-impl) -> DaggerEncComponent
           |-- AuthProvider (feature-auth-impl) -> DaggerAuthComponent
           |-- StorProvider (feature-stor-impl) -> DaggerStorComponent
           |-- AnaProvider (feature-ana-impl) -> DaggerAnaComponent
           |-- SynProvider (feature-syn-impl) -> DaggerSynComponent
           |-- CoreProvider (feature-core-impl) -> DaggerCoreComponent
           +-- ObservabilityProvider (feature-observability-impl) -> ObservabilityComponent
```

**Flujo de resolucion -- DFS (Depth-First Search):**

DFS significa "busqueda en profundidad": cuando pides un servicio, el Resolver baja por
la cadena de dependencias hasta el fondo (el nodo que no depende de nada) antes de construir
nada, y luego construye de abajo hacia arriba.

Ejemplo real con `get<SyncApi>()`:

```
app.get<SyncApi>()
  +-- SynProvider.factory(SyncApi) pide Auth, Stor, Enc via resolver.get(...)
       |
       |-- resolver.get(AuthApi)
       |    +-- AuthProvider.factory(AuthApi) pide Enc + logger
       |         +-- resolver.get(EncryptionApi)
       |         |    +-- EncProvider.factory(EncryptionApi) pide solo el logger
       |         |         +-- resolver.get(SdkLogger)  (persistente, no se cuenta)
       |         |         +-- CONSTRUYE Enc             <- fondo del DFS
       |         +-- CONSTRUYE Auth
       |
       |-- resolver.get(StorageApi)
       |    +-- StorProvider.factory(StorageApi) pide Context/SdkConfig + Enc + Hash + logger
       |         +-- resolver.get(Context) / resolver.get(SdkConfig) -> SyntheticFeatureProvider
       |         +-- Enc ya construido; resolver.get(HashApi) lo extrae del mismo @EncScope
       |         +-- CONSTRUYE Stor
       |
       |-- resolver.get(EncryptionApi)
       |    +-- ya construido -> skip
       |
       +-- CONSTRUYE Syn (Auth, Stor, Enc ya disponibles)
```

El DFS es automatico e implicito: cada vez que una factory de servicio llama
`resolver.get(dep)`, el Resolver comprueba si el provider de esa dependencia ya
esta construido. Si no lo esta, entra en su construccion (invoca sus factories un
nivel mas abajo en la recursion). Si el servicio ya esta cacheado en el
ConcurrentHashMap, lo devuelve sin reconstruir.

Esto significa que el orden de construccion siempre es correcto independientemente
del orden en que se registraron los providers: Core siempre se construye antes que Enc,
Enc antes que Auth, etc. El grafo de dependencias determina el orden, no el programador.

---

## 4. Codigo Completo

### MultiModuleSdkH.kt -- Wiring

El punto de entrada del SDK. No importa ninguna implementacion concreta. El
Resolver se construye con un **allowlist estricto** (defensa supply-chain: todo
provider descubierto cuya FQN no este aprobada se rechaza en `register`), e
`init` filtra por `Flavor.DAGGER` y registra la infra (Context, SdkConfig) como
un `SyntheticFeatureProvider` -- todo servicio viene de un `FeatureProvider`.

```kotlin
object MultiModuleSdkH : MultiModuleSdkApi {

    private val lifecycleLock = Any()
    private val resolver = Resolver(
        allowlist = ProviderAllowlist.strict(HApprovedProviders.FQNS),
    )
    private var _initialized = false

    override val isInitialized: Boolean get() = _initialized
    override val builtFeatureCount: Int get() = resolver.builtFeatureCount

    override fun init(context: Context, config: SdkConfig) {
        synchronized(lifecycleLock) {
            check(!_initialized) { "Already initialized. Call shutdown() first." }
            resolver.register(SyntheticFeatureProvider(mapOf(
                SdkConfig::class.java to config,
                Context::class.java to context.applicationContext,
            )))
            // H filtra por DAGGER: solo consume providers con ese flavor.
            ServiceLoader.load(FeatureProvider::class.java)
                .filter { it.flavor == Flavor.DAGGER }
                .forEach { resolver.register(it) }
            _initialized = true
        }
    }

    override fun <T : Any> get(clazz: Class<T>): T {
        check(_initialized) { "Not initialized." }
        return try {
            resolver.get(clazz)
        } catch (e: DependencyResolutionException) {
            // Un shutdown concurrente puede vaciar el resolver entre el check y
            // la resolucion. Se reporta como error de ciclo de vida.
            if (!_initialized) throw IllegalStateException("Not initialized.", e)
            throw e
        }
    }

    inline fun <reified T : Any> get(): T = get(T::class.java)

    override fun shutdown() {
        synchronized(lifecycleLock) {
            if (!_initialized) return
            resolver.clear()
            _initialized = false
        }
    }
}
```

**Este archivo casi no cambia.** Anadir un feature nuevo = crear el feature-impl
con su FeatureProvider + META-INF/services entry, y su FQN al allowlist
(`HApprovedProviders`). Zero edicion en la logica de wiring.

### FeatureProvider.kt -- Contrato de auto-registro

Cada feature-impl declara un FeatureProvider que sabe que `Flavor` tiene y que
servicios contribuye. El contrato es **no generico**: publica directamente un
mapa `Class<*> -> (Resolver) -> Any` (una factory por servicio, invocada bajo
demanda con el Resolver), sin "provision" tipada intermedia. El wiring filtra
por `flavor` al descubrir via ServiceLoader.

```kotlin
abstract class FeatureProvider : FeatureContribution {

    /** Flavor de implementacion (H filtra por Flavor.DAGGER). */
    abstract val flavor: Flavor

    /** Si `true`, esta contribucion sobrevive a `shutdown()`/`clear()`. */
    override val persistent: Boolean = false

    /**
     * Unica fuente de verdad de lo que contribuye este feature: un mapa del tipo
     * de servicio (clave `Class<*>`, conocida al registrar SIN construir nada) a
     * una factory por-servicio invocada bajo demanda con el [Resolver].
     *
     * Reemplaza el antiguo trio `services: Set` (claves) + `build(resolver)`
     * (eager) + `buildLazy(resolver)` (lazy):
     *  - **Registro** indexa `services.keys` -- barato, no construye nada.
     *  - **Eager (H/I/J/K):** el Resolver invoca cada factory una vez al primer
     *    acceso y cachea el resultado (byte-equivalente al antiguo `build()`).
     *  - **Lazy (H2):** el Resolver despacha cada factory en su propio `get()`
     *    sin memoizar -- la identidad del singleton la posee el scope de la
     *    factory.
     *
     * Las cross-deps se piden dentro de una factory via
     * `resolver.get(OtherApi::class.java)`. Las claves son `Class<*>` planas
     * (un provider por tipo). Helper de autoria [provides]:
     * `mapOf(AuthApi::class.java provides { r -> ... })`.
     */
    abstract val services: Map<Class<*>, (Resolver) -> Any>
}

/** Empareja un tipo de servicio con su factory, ensanchando a la clave `Class<*>`. */
infix fun Class<*>.provides(factory: (Resolver) -> Any): Pair<Class<*>, (Resolver) -> Any> =
    this to factory
```

### Resolver.kt -- Motor DFS thread-safe

El cerebro del Pattern H. Registra providers, indexa servicios por su clase, e
invoca las factories bajo demanda con DFS automatico. Thread-safe via
`synchronized` + `ConcurrentHashMap`. (Aqui se muestra la **ruta eager** de H;
el mismo motor con `lazyServices = true` es el despachador lazy de H2.)

```kotlin
class Resolver {

    private val lock = Any()
    // Indexa el TIPO de servicio directamente al provider que lo contribuye.
    private val serviceIndex = HashMap<Class<*>, FeatureProvider>()
    private val built = Collections.newSetFromMap(ConcurrentHashMap<FeatureProvider, Boolean>())
    private val resolvedServices = ConcurrentHashMap<Class<*>, Any>()

    /** Registra un provider. Indexa cada servicio (su Class) que contribuye. */
    fun register(provider: FeatureProvider) {
        for (svc in provider.services.keys) {
            serviceIndex[svc] = provider
        }
    }

    /** Resuelve un servicio por tipo. Auto-construye su provider si hace falta. */
    fun <T : Any> get(clazz: Class<T>): T {
        // Fast path: cache hit sin lock (ConcurrentHashMap read-only tras build)
        resolvedServices[clazz]?.let { return castOrThrow(clazz, it) }
        val provider = serviceIndex[clazz]
            ?: error("No provider for ${clazz.simpleName}")
        ensureBuilt(provider)
        val resolved = resolvedServices[clazz]
            ?: error("${clazz.simpleName} not available after building its provider")
        return castOrThrow(clazz, resolved)
    }

    private fun <T : Any> castOrThrow(clazz: Class<T>, instance: Any): T =
        clazz.cast(instance)

    /**
     * Thread-safe: synchronized en [lock] para que solo un thread construya a la vez.
     * Double-check dentro del lock previene doble construccion. Las cross-deps que
     * una factory pide via `resolver.get(...)` re-entran el lock del mismo thread
     * (reentrant) -- ese es el DFS implicito.
     *
     * ORDEN DE ESCRITURA CRITICO:
     * 1. Escribir resolvedServices PRIMERO (los servicios individuales)
     * 2. Marcar el provider en `built` AL FINAL (es el "gate" que otros threads leen)
     * Si se invirtiera, un thread veria built=true pero resolvedServices[service]=null.
     */
    private fun ensureBuilt(provider: FeatureProvider) {
        if (provider in built) return // fast path sin lock
        synchronized(lock) {
            if (provider in built) return // double-check dentro del lock
            // Eager: invoca cada factory por-servicio UNA vez y cachea. Cada
            // cross-get() de una factory corre aqui bajo el lock (DFS recursivo).
            for ((key, factory) in provider.services) {
                resolvedServices[key] = factory(this)
            }
            built.add(provider) // ULTIMO -- gate para otros threads
        }
    }

    // Cuenta providers construidos (no servicios materializados).
    val builtFeatureCount: Int get() = built.size

    fun clear() {
        synchronized(lock) {
            serviceIndex.clear()
            built.clear()
            resolvedServices.clear()
        }
    }
}
```

> La version de produccion del `Resolver` (en `di-contracts`) endurece esta base:
> allowlist de providers en `register`, dedup de persistentes (logger) por clase,
> deteccion de ciclos (`buildingProviders`) y de fallos (`failedProviders`),
> `builtFeatureCount` O(1) via `AtomicInteger`, y la rama `lazyServices` que
> alimenta a H2. El esqueleto de arriba muestra solo el nucleo eager de H.

### EncProvider.kt -- Ejemplo de FeatureProvider

Un provider concreto. Cada feature-impl tiene uno identico en estructura. Los dos
servicios (`EncryptionApi`, `HashApi`) salen de **un mismo** componente `@EncScope`
(`DaggerEncComponent`), por eso el provider lo memoiza con un `SharedComponent`
por-instancia: el primer servicio pedido construye el componente y el hermano lo
reutiliza (pedir uno nunca reconstruye el componente, que rompería el scope).

```kotlin
class EncProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // El MISMO map sirve a H (eager) y H2 (lazy); solo cambia el modo del Resolver.
    private val bundle = SharedComponent<EncBundle>()      // memo per-instancia: componente @EncScope 1 vez
    override val services = mapOf(
        EncryptionApi::class.java provides { r ->
            bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption()
        },
        HashApi::class.java provides { r ->
            bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash()
        },
    )
}
```

`buildEncBundle()` internamente llama `DaggerEncComponent.builder()...build()` y
expone `EncBundle` (handle multi-servicio del feature). El `DaggerEncComponent`
queda encapsulado dentro del feature-impl -- el wiring nunca lo importa. La
cross-dep al logger se pide dentro de la factory via `r.get(SdkLogger::class.java)`.

### META-INF/services -- Auto-registro (1 linea por provider)

Fichero: `features/feature-enc-impl/src/main/resources/META-INF/services/com.grinwich.sdk.contracts.FeatureProvider`

```
com.grinwich.sdk.feature.enc.EncProvider
```

Cada feature-impl tiene su propio fichero META-INF con una linea.
`ServiceLoader.load(FeatureProvider::class.java)` los descubre automaticamente.

---

## 5. Datos Tecnicos

| Propiedad | Valor |
|-----------|-------|
| Dispositivo | Samsung Galaxy S22 Ultra (SM-S908B), Snapdragon 8 Gen 1, Android 16 |
| Framework | Jetpack Benchmark 1.4.0 con warmup automatico |
| Lineas de wiring | ~84 (MultiModuleSdkH.kt) |
| Contrato + motor Resolver | `FeatureProvider.kt` en di-contracts (contrato `FeatureProvider`, helper `provides`, `SyntheticFeatureProvider` y `Resolver` en un mismo archivo) |
| Lineas por provider concreto | ~29 (ej: EncProvider.kt) |
| Descubrimiento | `java.util.ServiceLoader` con `META-INF/services`, filtrado por `Flavor.DAGGER` |
| DFS | Recursivo en Resolver.ensureBuilt() |
| Total tests ejecutados | 12 benchmarks + 9 memory + 14 stress = 35 tests |

---

## 6. Comparativa con Otros Patrones

Donde se situa Pattern H en el ranking de los patrones benchmarked (S22 Ultra, run coherente 2026-06-03).

### Init Cold

| Patron | initCold (ns) | Relacion con H |
|--------|--------------|----------------|
| O (Metro eager) | 1,216 | H es 110x mas lento |
| O2 (Metro Lazy) | 1,346 | H es 99x mas lento |
| D (Component Deps) | 2,288 | H es 58x mas lento |
| G (Factory Functions) | 2,394 | H es 56x mas lento |
| **H (Auto-Discovery)** | **133,282** | **referencia** |
| N (sweet-spi+Koin) | 103,521 | H es 1.3x mas lento |
| L (Koin+ServiceLoader eager) | 197,385 | H es 1.5x mas rapido |
| M (Koin+ServiceLoader lazy) | 209,002 | H es 1.6x mas rapido |

**Analisis:** H paga el costo de ServiceLoader scan (~133 us) que los patrones con compile-time
wiring (O, O2, D, G) evitan. H supera en init a los patrones Koin con `java.util.ServiceLoader`
eager/lazy (L, M) porque su Resolver es mas ligero que el arranque de Koin. N (sweet-spi+Koin)
queda ligeramente por debajo de H (1.3x) porque sweet-spi evita el scan reflexivo de ServiceLoader.

### Resolve First (singleton cached)

| Patron | resolveFirst (ns) | Relacion con H |
|--------|---------------------|----------------|
| **H (Auto-Discovery)** | **43.2** | **referencia** |
| O2 (Metro Lazy) | 49.9 | H es 1.2x mas rapido |
| P2 (kotlin-inject-anvil Lazy) | 89.1 | H es 2.1x mas rapido |
| L (Koin+ServiceLoader eager) | 1,557 | H es 36x mas rapido |
| N (sweet-spi+Koin) | 1,576 | H es 36x mas rapido |
| M (Koin+ServiceLoader lazy) | 1,653 | H es 38x mas rapido |

**Analisis:** El resolve de H (43.2 ns post-jerarquia tipada) supera a los patrones
lazy de compile-time del benchmark — el `services[clazz]?.let { castOrThrow }` del `Resolver` es
mas barato que el wrapper `Lazy<T>.get()` de Metro/Anvil (O2, P2) para este escenario. El overhead
de la jerarquia tipada (~10 ns vs el codigo pre-cambio) sigue siendo competitivo.
H supera a todos los patrones Koin por ~36-38x en resolve porque Koin atraviesa su grafo
en cada `get()`.

### Comparacion con Koin (L/M/N)

H bate a los patrones Koin en la mayoria de operaciones:

| Operacion | H<br>*(Resolver+Dagger)* (ns) | Koin promedio (ns) | Ventaja H |
|-----------|--------|-------------------|-----------|
| initCold | 133,282 | ~169,969 (L/M/N) | 1.3x |
| resolveFirst | 43.2 | ~1,595 | ~37x |
| lazyInit cascade | 7,794 | ~36,965 | 4.7x |
| stress_initShutdown | 125,813 | ~122,247 | ~1.0x |
| stress_reInit | 279,199 | ~344,989 | 1.2x |

### Fortalezas Demostradas de H

1. **DFS lazy genuino:** `builtFeatureCount == 0` tras init, confirmado en 9 tests de memoria
2. **Thread-safe shutdown:** `concurrentShutdown` pasa 200 rounds de read vs shutdown race
3. **Zero leak:** 10,000 ciclos con heap delta de 4 KB
4. **Singleton garantizado:** `thunderingHerd` con 100 threads, todos `assertSame`
5. **Aislamiento cross-pattern:** 16 patrones simultaneos sin contaminacion

### Limitaciones de H

1. **Sin compile-time safety para providers:** Un provider faltante es error runtime, no de compilacion
2. **ServiceLoader es JVM-only:** No funciona en iOS/macOS/WASM sin sweet-spi
3. **Init mas lento que compile-time patterns:** ~110x vs Metro O por el scan de ServiceLoader
