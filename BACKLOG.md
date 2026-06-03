# Backlog

Ideas y trabajo futuro para el catálogo de patrones DI. No bloqueante; se aborda en sesiones futuras.

---

## Patrón: variante lazy-factory para kotlin-inject ("H2 para KI", p.ej. `J2`)

**Idea.** Un hermano lazy-factory del patrón J (kotlin-inject), análogo a cómo H2 lo es de H.
Hoy H2 hace que `EncProvider.buildLazy()` devuelva factories por servicio
(`{ component.encryption() }`) y el `Resolver` (modo `lazyServices`) las despacha **sin
memoizar** — delegando la identidad del singleton al `@EncScope` de Dagger. Un `J2`
equivalente haría lo mismo sobre los componentes de **kotlin-inject** (`EncKIProvider` y
compañía), demostrando la delegación de singleton al scope de kotlin-inject (`@SingleIn`).

**Por qué merece existir.** Completa el espacio de diseño: H2 demuestra delegación de
singleton a un `@Scope` de Dagger en la frontera del Resolver; un `J2` lo demostraría para
kotlin-inject. Es un punto de comparación natural y didáctico en el catálogo.

**El requisito previo (importante — riesgo latente detectado en la auditoría de scopes).**
Los `@Provides` de los componentes kotlin-inject (`EncKIProvider`, etc.) están **sin scope**
hoy. Son seguros **solo** porque el camino eager (`build()`) lee cada servicio **una vez** y
el `Resolver` cachea el resultado. Un `buildLazy` flavor-KI que devolviera
`{ component.encryption() }` llamaría al accessor del componente en **cada `get()`**, y como
el `@Provides` no tiene scope (sin DoubleCheck), **devolvería instancias distintas** →
rompería el contrato de singleton. Es la clase clásica de bug de scope en DI: un accessor
llamado N veces devuelve N instancias en vez de una.

Por tanto `J2` necesitaba antes:
1. ✅ **HECHO (2026-06)** — Anotados con un `@me.tatarka.inject.annotations.Scope` propio
   (`EncKIScope`, `AuthKIScope`, `StorKIScope`, `AnaKIScope`, `SynKIScope`) tanto el
   `@Component` como cada `@Provides fun` en `features/feature-*-impl/.../*KIProvider.kt`.
   Cero impacto en el patrón J actual (eager lee una vez); ahora los componentes KI son
   singletons de scope como el resto del catálogo, y el riesgo latente queda eliminado.
   (Core KI es no-op y Observability KI usa `buildLogger()` singleton — no requieren scope.)
2. Pendiente: implementar el wiring `J2` (`sdk/wiring-j2`, Resolver `lazyServices = true`
   filtrando `Flavor.KI`, con un `EncKIProvider.buildLazy` que despache `{ component.encryption }`)
   + registrarlo en benchmarks/docs, análogo a H2.

**Estado.** Solo queda el trabajo aditivo (#2). El prerrequisito de scopes (#1) ya está
aplicado y se valida con `scopeIdentity_J` (StressTortureTest). Referencia: H2
(`sdk/wiring-h2`, `EncProvider.buildLazy`, `docs/pattern-h2-benchmark-report.md`).
