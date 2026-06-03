# Reporte de Benchmarks: Pattern H2 (Lazy-Factory + delegacion de singleton a scopes)

**Patron:** H2 -- Auto-Discovery con FeatureProviders + **Resolver como despachador lazy puro**
**Modulo:** `sdk/wiring-h2`
**Framework interno:** Dagger 2 (`@EncScope` y demas scopes dentro de cada feature-impl)
**Descubrimiento:** `ServiceLoader.load(FeatureProvider::class.java)` filtrado por `Flavor.DAGGER` (identico a H)

**Dispositivo:** Samsung Galaxy S22 Ultra (SM-S908B) -- Snapdragon 8 Gen 1, 8 nucleos, 2.8 GHz, Android 16
**Framework de medicion:** Jetpack Benchmark 1.4.0 (`AndroidBenchmarkRunner`)
**Metrica reportada:** mediana de `timeNs` (5-50 iteraciones, ajustadas por varianza)
**Build type:** release (`isMinifyEnabled = false`)
**Profiling:** `profiling.mode=None` (sin overhead de method-tracing)
**Run dedicado:** `patterns=H,H2` para comparar el par eager/lazy aislado
**Fecha:** 2026-06-03 (run coherente, mismo dispositivo y sesion que el resto del catalogo)

---

## 1. Tesis: que distingue H2 de H

H **ya es lazy a nivel de provider** (`build()` se invoca en el primer `get()`), pero
`build()` devuelve un `Map<Class<*>, Any>` **ya materializado** y el `Resolver` lo cachea
entero de golpe. Si un provider expone varios servicios desde **un mismo componente con
scope** (el unico caso del grafo: `EncProvider` -> `EncryptionApi` + `HashApi` desde un
`@EncScope` component), pedir uno materializa el otro tambien.

H2 cambia el contrato del `Resolver` a **despachador lazy puro** (`lazyServices = true`):

- `buildLazy()` registra **una factory por servicio** (`{ component.encryption() }`,
  `{ component.hash() }`). El componente Dagger se crea **una vez** (barato), pero cada
  servicio se instancia solo en su propio `get()`.
- El `Resolver` **no memoiza**: despacha la factory en cada `get()`. La **identidad del
  singleton la posee el scope de Dagger** (`@EncScope` DoubleCheck), no el `Resolver`.

Es la traduccion directa de `register(clazz, () -> T)` a este catalogo, y delega la
responsabilidad real del singleton al framework. Difiere de O2/P2/Q2 (que usan `Lazy<T>`
del framework en el **punto de inyeccion**): H2 delega en la **frontera del Resolver**.

> **Contrato:** en modo lazy la factory debe ser idempotente (delegar a un scope o capturar
> un valor). Una factory con constructor crudo (`{ DefaultFooService() }`) devuelve instancia
> nueva por `get()` — el `Resolver` ya no impone singleton. Es intencional.

---

## 2. Resultados de rendimiento (S22 Ultra, ns)

La ventaja por-servicio solo es observable en **providers multi-servicio consumidos
parcialmente**. Como el unico provider multi-servicio del grafo real (`Enc`) tiene servicios
triviales (`Hash`), se anadio un provider sintetico "pesado" (6 servicios con coste de
construccion real) registrado directamente sobre un `Resolver` eager vs lazy, para aislar y
cuantificar el techo de la ventaja.

Mediana de `timeNs`, run coherente 2026-06-03 (S22 Ultra, `profiling.mode=None`).

| Escenario | eager (H) | lazy (H2) | Delta | allocs H -> H2 |
|---|---:|---:|---|---|
| **heavyPartial** — pedir 1 de 6 servicios caros | 26.782 | **6.424** | **H2 −76% (4,2× mas rapido)** | 34 -> 35 |
| **heavyFull** — pedir los 6 servicios | 27.198 | 27.723 | H2 +1,9% mas lento | 34 -> 40 |
| **realEncResolve** — grafo real, solo `Encryption` (nunca `Hash`) | 2.950 | 3.099 | H2 +5,1% mas lento | 21 -> 22 |

### Interpretacion

- **heavyPartial (la ventaja):** cuando consumes 1 de 6 servicios y los otros 5 son caros,
  H2 **no los construye** -> 4,2× mas rapido. Es el caso de uso que justifica el patron:
  un componente con scope que publica muchos servicios de los que la app usa pocos.
- **heavyFull (el reverso honesto):** si acabas usando los 6, H2 es ~1,9% mas lento — paga el
  dispatch por-servicio y unas pocas allocs extra de lambdas, sin ahorrar nada.
- **realEncResolve (el grafo real):** H2 es **+5% mas lento**. `Hash` (`DefaultHashService`)
  es tan barato de construir que el overhead del dispatch lazy supera al ahorro de no
  construirlo. **En el grafo actual del demo, H2 es una ligera perdida neta.**

**Punto de equilibrio:** H2 gana cuando `(servicios_no_usados × coste_construccion) >
(servicios_totales × overhead_dispatch)`. Con servicios triviales nunca compensa; con
servicios caros (red, crypto, parsing en el constructor) gana en grande. Es el mismo
hallazgo que el repo ya documenta para eager-vs-lazy, pero a **granularidad de servicio**.

---

## 3. Prueba determinista de la laziness por-servicio

`ResolverTest` (JVM, `di-contracts`) prueba el deferral por-servicio con **contadores de
construccion reales** en un provider de test (`TwoSvcLazyProvider`, cuyas factories memoizan via
`kotlin.Lazy`, simulando el `@Scope` de Dagger). Sin sondas en codigo de produccion:

```kotlin
// Resolver(lazyServices = true) + provider con servicios A y B
resolver.get(ServiceA::class.java)
assertEquals(1, provider.countA.get())   // A construido
assertEquals(0, provider.countB.get())   // B NO construido — su factory nunca se despacho

resolver.get(ServiceB::class.java)
assertEquals(1, provider.countB.get())   // B construido a su propio get()
```

El contraste con eager esta en el mismo archivo: en `Resolver(lazyServices = false)`, pedir A
construye **tambien** B (`countB == 1`). Los contadores cuentan construcciones dentro del
"scope" (la `Lazy`), confirmando que la identidad la posee el scope, no el Resolver. En el
grafo real, el benchmark `heavyPartial` (4,2× mas rapido) es la evidencia on-device de que los
servicios no usados no se construyen.

---

## 4. Simetria con H (correctness)

`builtFeatureCount` sigue siendo **por-provider** (cuenta providers construidos, no servicios
materializados), asi que H2 reporta **identico** a H en toda la suite de memoria. Verificado en
S22 Ultra (`MemoryBehaviorTest`, `patterns=H,H2`, todos PASS):

| Etapa | H2 `builtFeatureCount` | == H |
|---|---:|:---:|
| afterInit | 0 | ✅ |
| afterEnc | 1 | ✅ |
| afterAna | 1 | ✅ |
| afterSync | 5 | ✅ |
| fullGraph | 6 | ✅ |

`leakDetection_H2` (1.000 ciclos, delta heap < 2.048 KB), `freshInstances_H2`,
`shutdown_H2` y todos los `StressTortureTest` H2 (thunderingHerd, singleton, concurrentBuild,
loggerPersistence, contextPersistence, ...) — PASS. La identidad de singleton bajo 100 threads
(`thunderingHerd`) y 10.000 `assertSame` (`singleton`) pasan **porque `@EncScope` mantiene la
identidad**, confirmando que el scope, no el Resolver, es el dueño.

---

## 5. Diseño (delegacion pura)

```kotlin
// EncProvider.buildLazy — solo afecta a quien use el Resolver en modo lazy (H2)
override fun buildLazy(resolver: Resolver): Map<Class<*>, () -> Any> {
    val bundle = buildEncBundle(resolver.get(SdkLogger::class.java)) // componente @EncScope: 1 vez
    return mapOf(
        EncryptionApi::class.java to { bundle.encryption() }, // diferido; @EncScope memoiza
        HashApi::class.java       to { bundle.hash() },       // nunca se invoca si no pides Hash
    )
}
```

```kotlin
// Resolver.get() — rama lazy: despacho puro, sin cache
if (lazyServices) {
    val factory = serviceFactories[clazz] ?: throw ServiceNotAvailableException(...)
    return castOrThrow(clazz, factory())   // identidad la posee el scope de la factory
}
```

La ruta **eager (H/I/J/K) no cambia**: sigue materializando el `build()` y cacheando en
`resolvedServices` (el Resolver es el dueño del singleton). El flag `lazyServices` (default
`false`) no introduce cambio de comportamiento en la ruta eager — verificado por la bateria
de tests unitarios JVM de `di-contracts`.

| | H (eager) | **H2 (lazy)** | O2/P2/Q2 (framework lazy) |
|---|---|---|---|
| Granularidad laziness | provider | **servicio** | binding |
| Dueño del singleton | Resolver (cache) | **scope de Dagger (`@Scope`)** | scope del framework |
| Mecanismo | `build()` -> Map materializado | **factory `() -> T` despachada** | `Lazy<T>` en inyeccion |
| Gana cuando | — | **multi-servicio + consumo parcial + servicios caros** | re-init frecuente |

---

## 6. Conclusion

H2 es un punto **genuinamente nuevo** en el espacio de diseño del catalogo: delega la
responsabilidad del singleton al scope del framework via factory lambdas en la frontera del
`Resolver`. La idea es correcta y la implementacion fiel (`@EncScope` posee la identidad; el
Resolver solo despacha).

La **ventaja de rendimiento es condicional**: gana 4,2× cuando difiere servicios caros de un
provider multi-servicio consumido parcialmente, pero es una ligera perdida (+5%) en el grafo
real del demo, donde el unico servicio diferible (`Hash`) es trivial. Resultado honesto y
documentable — el valor principal es **arquitectonico y didactico** (demostrar la tecnica de
delegar singletons a scopes), con un benchmark que cuantifica exactamente cuando paga la pena.

**Recomendacion de uso:** elegir H2 sobre H solo si tienes providers que publican varios
servicios pesados desde un componente con scope y las apps consumen tipicamente un subconjunto.
En caso contrario, H (eager-dentro-de-build) es mas simple y marginalmente mas rapido.
