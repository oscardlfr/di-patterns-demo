# Resultados de Benchmark -- Patrones Monoliticos

> **Números:** run coherente 2026-06-03 (S22 Ultra, mediana de `timeNs`). Fuente canónica: [`benchmark-summary-s22-ultra.txt`](../benchmark-summary-s22-ultra.txt).

Mediciones de rendimiento para los cuatro patrones monoliticos con benchmark real
(Dagger B, Dagger C, Koin, Hybrid). El patron A (educativo) no tiene benchmarks
dedicados porque no ofrece lazy init ni features separadas -- todo esta en un unico
`@Component`.

Para la descripcion de cada patron, ver [patterns-overview.md](patterns-overview.md).

> **Nota sobre la fecha de medicion (2026-04-19):** los 4 SDKs monoliticos (DaggerB,
> DaggerC, KoinSdk, Hybrid) tambien fueron actualizados para usar `buildLogger()`
> singleton en vez de `AndroidSdkLogger()` directo. Los numeros de esta tabla reflejan
> esa homogeneizacion. Variance inherente de DiBenchmark al correr en sub-suites
> multiples durante la campana de benchmarking -- valores representativos (mediana
> entre runs); re-medicion dedicada queda pendiente para futuras iteraciones.

---

## 1. Dispositivo y condiciones

| Parametro | Valor |
|-----------|-------|
| Dispositivo | Samsung Galaxy S22 Ultra |
| SoC | Snapdragon 8 Gen 1 |
| Sistema operativo | Android 16 |
| Framework de benchmark | Jetpack Benchmark 1.4.0 |
| Metrica | Mediana (nanosegundos) |
| Iteraciones | Minimo 5 warmup + 5 medicion (auto-ajuste del framework) |
| Condiciones | Pantalla apagada, modo avion, perfil de rendimiento fijo |
| Facades | Facades reales del SDK (DaggerBSdk, DaggerCSdk, KoinSdk, bridge) |

Todos los benchmarks ejecutan operaciones a traves de las facades publicas del SDK,
no contra los Components internos. Esto mide el coste real que experimenta el consumidor.

---

## 2. Tabla principal de resultados

| Test | Dagger B | Dagger C | Koin | Hybrid | Mejor |
|------|----------|----------|------|--------|-------|
| **initCold** | 4,919 ns | 5,809 ns | 75,912 ns | 60,821 ns | Dagger B |
| **resolveFirst** | 15.0 ns | 39.1 ns | 912 ns | 2.7 ns | Hybrid |
| **resolveCached (bridge)** | -- | -- | -- | 2.8 ns | Hybrid |
| **lazyInit noDeps** | 360 ns | 500 ns | ~10,000 ns | -- | Dagger B |
| **lazyInit cascade** | 3,224 ns | 3,563 ns | 31,827 ns | -- | Dagger B |
| **crossFeatureOp** | 4,178,982 ns | 4,176,516 ns | 4,193,235 ns | 3,428,718 ns | Hybrid |

### Definicion de cada test

- **initCold**: Crear el SDK desde cero con todas las features (shutdown + init).
  Incluye creacion de Components, instanciacion de servicios y registro en el grafo.
- **resolveFirst**: Primer acceso a un servicio singleton despues de init. Mide el
  coste de la primera resolucion (Dagger: acceso a campo volatil; Koin: HashMap lookup;
  Hybrid: campo Dagger cached post-bridge).
- **resolveCached (bridge)**: Acceso repetido a un servicio a traves del bridge Dagger
  del patron Hybrid. Identico al resolve de Dagger puro porque el `@Singleton` ya cacheo
  la instancia.
- **lazyInit noDeps**: `getOrInitModule()` de una feature sin dependencias (Analytics).
  Mide el coste de crear un Component aislado.
- **lazyInit cascade**: `getOrInitModule()` de una feature con dependencias transitivas
  (Sync necesita Auth + Storage + Encryption). Mide la cascada completa.
- **crossFeatureOp**: Operacion `sync.sync()` que invoca Auth, Storage y Encryption
  internamente. Mide el rendimiento post-init de operaciones de negocio reales.

---

## 3. Analisis por categoria

### 3.1 Inicializacion en frio (initCold)

| Ranking | Patron | Tiempo | Factor vs mejor |
|---------|--------|--------|-----------------|
| 1 | Dagger B | 4,919 ns | 1.0x |
| 2 | Dagger C | 5,809 ns | 1.2x |
| 3 | Hybrid | 60,821 ns | 12.4x |
| 4 | Koin | 75,912 ns | 15.4x |

Dagger B y C crean Components Dagger (codegen puro, sin reflexion). Los objetos generados
por KSP son factories directas -- la inicializacion es construccion de objetos Java.

Koin e Hybrid pagan el coste del contenedor Koin: creacion de `koinApplication`,
registro de modulos en HashMaps internos, y resolucion eager de singletons. Hybrid
ademas crea el `SdkBridgeComponent` Dagger, pero este coste es marginal frente al
de Koin.

**En contexto:** el peor caso (Koin, 75,912 ns) = ~76 microsegundos. Un `Application.onCreate()`
tipico tarda 200-500 milisegundos. La inicializacion del SDK es menos del 0.04% del arranque.

### 3.2 Resolucion de servicios (resolveFirst)

| Ranking | Patron | Tiempo | Factor vs mejor |
|---------|--------|--------|-----------------|
| 1 | Hybrid | 2.7 ns | 1.0x |
| 2 | Dagger B | 15.0 ns | 5.5x |
| 3 | Dagger C | 39.1 ns | 14.3x |
| 4 | Koin | 912 ns | 334.2x |

Hybrid gana porque el `@Singleton` de Dagger cachea la instancia en un campo. Acceder
a un campo es ~2.7 ns. Dagger B accede a un campo volatil con double-check locking (~15 ns).
Dagger C itera sobre los `FeatureInitializer` registrados buscando quien provee el
servicio (~39 ns).

Koin resuelve via HashMap lookup + type matching (~912 ns). Es el mas lento en
resolucion, pero sigue siendo sub-microsegundo.

### 3.3 Inicializacion lazy (lazyInit)

| Ranking | Patron | noDeps | cascade |
|---------|--------|--------|---------|
| 1 | Dagger B | 277 ns | 3,224 ns |
| 2 | Dagger C | 341 ns | 3,563 ns |
| 3 | Koin | 6,477 ns | 31,827 ns |

Lazy init mide la capacidad de anadir features al SDK despues de `init()`. Dagger crea
un nuevo Component por feature (~277-341 ns). Koin ejecuta `loadModules()` que registra
nuevos bindings en el HashMap del `koinApplication` (~6,477 ns).

La cascada de Dagger B (Sync con 3 dependencias transitivas) tarda ~1.5 microsegundos.
La de Koin tarda ~21 microsegundos. Ambos son imperceptibles para el usuario.

El Hybrid no tiene benchmarks de lazy init separados porque las features lazy
no pasan por el bridge Dagger -- se acceden directamente via `KoinSdk.get()`,
con el mismo rendimiento que Koin puro.

### 3.4 Operaciones cross-feature (crossFeatureOp)

| Ranking | Patron | Tiempo | Factor vs mejor |
|---------|--------|--------|-----------------|
| 1 | Hybrid | 3,428,718 ns | 1.0x |
| 2 | Dagger C | 4,176,516 ns | 1.22x |
| 3 | Dagger B | 4,178,982 ns | 1.22x |
| 4 | Koin | 4,193,235 ns | 1.22x |

La operacion `sync.sync()` invoca logica de negocio real (Auth, Storage, Encryption).
En el run coherente 2026-06-03 los patrones monoliticos muestran crossFeatureOp en el rango
~3.4-4.2M ns porque la operacion `sync.sync()` ahora atraviesa persistencia real (DataStore,
I/O a disco). Los tiempos son dominados por la logica de negocio y el I/O, no por la resolucion DI.

**Nota:** Los patrones multi-modulo muestran crossFeatureOp en el mismo rango (~2.2-4.3M ns)
por la misma razon: Storage usa DataStore (I/O real a disco). La diferencia entre patrones
no se debe al framework DI sino al mecanismo de almacenamiento subyacente.

**Conclusion:** Post-init, todos los patrones monoliticos son equivalentes. La eleccion del
framework DI es invisible en operaciones de negocio.

---

## 4. Conclusiones

### 4.1 Rendimiento puro

Dagger B es el patron monolitico mas rapido en inicializacion (4,919 ns) y lazy init
(277 ns). Hybrid es el mas rapido en resolucion post-init (2.7 ns) gracias al cache
`@Singleton` de Dagger.

### 4.2 Diferencias imperceptibles

Las diferencias atribuibles al framework DI (init y resolve) estan muy por debajo de 1 milisegundo:

- initCold: ~4.9 microsegundos (Dagger B) vs ~76 microsegundos (Koin) = ~71 microsegundos de diferencia
- resolveFirst: 2.7 ns (Hybrid) vs 912 ns (Koin) = ~909 nanosegundos de diferencia
- crossFeatureOp: ~3.4 ms (Hybrid) vs ~4.2 ms (Koin) = ~0.8 ms de diferencia, dominada por el I/O a disco (DataStore), no por la resolucion DI

Un frame de Android a 60 FPS son 16.6 milisegundos. Ninguna de estas diferencias
es perceptible por el usuario ni afecta al rendimiento de la aplicacion.

### 4.3 Trade-offs reales

La eleccion entre patrones monoliticos no deberia basarse en rendimiento. Los
trade-offs reales son:

| Criterio | Dagger (B/C) | Koin | Hybrid |
|----------|-------------|------|--------|
| Errores en compilacion | Si | No | Parcial (bridge Dagger) |
| KMP compatible | No | Si | Si (SDK Koin, bridge Android) |
| Codegen / build time | ~2-4s extra (KSP) | 0s extra | ~1s extra (bridge KSP) |
| Complejidad estructural | Media-Alta | Baja | Alta |
| Escalabilidad 50+ | B: No (God Object); C: Si (grafo) pero facade `when` crece | Si (facade inmutable via koin.get) | Si (hereda Koin) |
| **Wiring del facade inmutable (Req 11)** | **No** -- B tiene `when (clazz)` en `DaggerBSdk.get()`; C tiene `when (serviceClass)` por Component wrapper (5 lugares) | **Si** -- `koin.get()` runtime nativo | **Si** -- hereda de Koin |

**Nota sobre Req 11 (wiring del facade)**: B y C comparten con los compile-time multi-modulo
(Q/Q2/O/O2/P/P2) el mismo problema estructural: un `when (clazz)` manual en el facade que
crece por cada servicio expuesto. Para SDKs monoliticos el coste es menor (pocas features),
pero a 20+ servicios cada API anadida requiere editar el facade. Koin e Hybrid cumplen Req 11
nativamente (no hay `when` -- `koin.get(clazz)` resuelve via registry runtime). Ver
`docs/shared/requirements.md` Req 11 para definicion completa del criterio.

### 4.4 Recomendacion

Elegir el patron basandose en las restricciones del equipo y del proyecto:

- **Compile-time safety critica** -- Dagger B o C (aceptar coste de Req 11 manual)
- **Velocidad de desarrollo / equipo junior** -- Koin (facade inmutable incluido)
- **SDK KMP con consumidores Dagger** -- Hybrid
- **Rendimiento** -- Irrelevante. Todos son suficientes.
