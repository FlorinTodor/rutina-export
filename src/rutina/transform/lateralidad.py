"""Ejercicios a un solo lado y como se anotan sus repeticiones.

Un ejercicio unilateral se hace con un brazo (o una pierna) cada vez, y Hevy
deja anotar la serie como uno quiera. Hay dos costumbres:

    suma       x12 significa 6 por brazo. Es la de esta casa.
    por_lado   x12 significa 12 con cada brazo, que es lo que asume Hevy.

La diferencia no es cosmetica. El 1RM estimado y la doble progresion salen de
las repeticiones de UN lado, asi que con la costumbre "suma" y sin corregir
pasan dos cosas feas: un jalon unilateral anotado a 24 entra en Epley como una
serie de 24 repeticiones (que Epley descarta, porque por encima de 12 ya no
estima nada), y la progresion manda subir peso cuando en realidad todavia
quedan repeticiones por meter.

Los numeros impares son deliberados: 13 es 7 con el brazo fuerte y 6 con el
otro. Por eso el reparto redondea hacia abajo, que es lo que han hecho los dos
brazos.

El volumen NO se toca. Los kilos movidos son peso x repeticiones totales, y
esa cuenta ya sale bien con las dos costumbres: seis repeticiones por brazo a
10 kg son los mismos 120 kg que doce repeticiones a 10 kg.
"""

from __future__ import annotations

import unicodedata

SUMA = "suma"
POR_LADO = "por_lado"

# Se miran sobre el titulo en minusculas y sin acentos. Van en los dos idiomas
# porque Hevy congela en cada entreno el nombre traducido del momento, y el
# historial de un mismo ejercicio puede tener titulos en ingles y en espanol.
PATRONES = (
    "unilateral",
    "single arm",
    "single-arm",
    "one arm",
    "one-arm",
    "single leg",
    "single-leg",
    "one leg",
    "iso-lateral",
    "isolateral",
    "concentration curl",
    "curl concentrado",
    "a un brazo",
    "a una mano",
    "por brazo",
    "por lado",
)

_modo = SUMA
_extra: frozenset[str] = frozenset()
_excluidos: frozenset[str] = frozenset()


def configurar(modo: str = SUMA, extra=(), excluir=()) -> None:
    """Fija la costumbre y las excepciones. Se llama una vez, al arrancar.

    `extra` y `excluir` son ids de plantilla de Hevy, no titulos: el id es
    inmutable y el titulo cambia con el idioma de la app.
    """
    global _modo, _extra, _excluidos
    _modo = modo if modo in (SUMA, POR_LADO) else SUMA
    _extra = frozenset(x.strip() for x in extra if x and x.strip())
    _excluidos = frozenset(x.strip() for x in excluir if x and x.strip())


def _normalizar(texto: str) -> str:
    limpio = unicodedata.normalize("NFKD", texto).encode("ascii", "ignore").decode()
    return limpio.lower()


def es_unilateral(titulo: str, template_id: str | None = None) -> bool:
    """Si el ejercicio se hace un lado cada vez.

    Primero manda la configuracion (por id de plantilla) y despues el nombre.
    Hay ejercicios que no lo dicen en el titulo -por ejemplo un elevacion
    lateral en polea, que se hace de uno en uno por fuerza-: esos se listan a
    mano en config.toml.
    """
    if template_id:
        if template_id in _excluidos:
            return False
        if template_id in _extra:
            return True
    nombre = _normalizar(titulo or "")
    return any(p in nombre for p in PATRONES)


def reps_por_lado(reps: int | None, titulo: str,
                  template_id: str | None = None) -> int | None:
    """Las repeticiones que hizo un solo brazo (o una sola pierna).

    Para todo lo demas, las repeticiones anotadas tal cual.
    """
    if reps is None:
        return None
    if _modo != SUMA or not es_unilateral(titulo, template_id):
        return reps
    # 13 = 7 + 6: se queda con lo que hicieron los dos, no con el brazo bueno
    return max(1, reps // 2)
