"""Los unilaterales se anotan sumando los dos brazos, y eso descuadraba dos
numeros.

Un jalon unilateral a 24 no es una serie de 24 repeticiones: son 12 con cada
brazo. Antes de esto, Epley descartaba la serie entera por pasarse del corte de
12, y la doble progresion mandaba subir peso a las 12 anotadas -o sea a las 6
por brazo- con medio rango todavia por delante.

El volumen es lo unico que ya salia bien, y sigue igual: los kilos movidos son
los mismos se repartan como se repartan.
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from rutina.dashboard import _siguiente
from rutina.models import SetRecord
from rutina.transform import lateralidad

UNILATERALES = [
    "Jalon Unilateral Maquina",
    "Single Arm Cable Row",
    "Single Arm Lat Pulldown",
    "Iso-Lateral Row (Machine)",
    "Reverse Fly Single Arm (Cable)",
    "Concentration Curl",
    "Extensión De Pierna Unilateral",   # con acento, que no lo despiste
]

A_DOS_BRAZOS = [
    "Lateral Raise (Dumbbell)",
    "Bench Press (Smith Machine)",
    "Spider Curl (Dumbbell)",
    "Triceps Pushdown",
]


def serie(titulo: str, reps: int, peso: float = 10.0,
          template_id: str | None = None) -> SetRecord:
    return SetRecord(
        workout_id="w", exercise_index=0, exercise_title=titulo,
        exercise_template_id=template_id, set_index=0, set_type="normal",
        weight_kg=peso, reps=reps, distance_meters=None, duration_seconds=None,
        rpe=None,
    )


# ---------------------------------------------------------------- reconocer

def test_los_reconoce_por_el_nombre():
    lateralidad.configurar(lateralidad.SUMA)
    for titulo in UNILATERALES:
        assert lateralidad.es_unilateral(titulo), titulo
    for titulo in A_DOS_BRAZOS:
        assert not lateralidad.es_unilateral(titulo), titulo
    print(f"{len(UNILATERALES)} unilaterales reconocidos por el titulo, "
          f"{len(A_DOS_BRAZOS)} a dos brazos fuera")


def test_la_configuracion_manda_sobre_el_nombre():
    # una elevacion lateral en polea es unilateral y no lo dice en el titulo
    lateralidad.configurar(lateralidad.SUMA, extra=["BE289E45"], excluir=["AA1EB7D8"])
    assert lateralidad.es_unilateral("Lateral Raise (Cable)", "BE289E45")
    assert not lateralidad.es_unilateral("Iso-Lateral Row (Machine)", "AA1EB7D8")
    lateralidad.configurar(lateralidad.SUMA)
    print("las excepciones de config.toml pesan mas que el nombre")


# ---------------------------------------------------------------- repartir

def test_reparte_entre_los_dos_brazos():
    lateralidad.configurar(lateralidad.SUMA)
    assert serie("Single Arm Cable Row", 24).reps_lado == 12
    # 13 son 7 y 6: lo que han hecho los dos brazos son 6
    assert serie("Concentration Curl", 13).reps_lado == 6
    # y una sola repeticion no puede quedarse en cero
    assert serie("Single Arm Cable Row", 1).reps_lado == 1
    # los de dos brazos no se tocan, aunque el numero sea impar
    assert serie("Lateral Raise (Dumbbell)", 13).reps_lado == 13
    print("24 -> 12 por brazo · 13 -> 6 · los bilaterales intactos")


def test_con_la_costumbre_de_hevy_no_reparte():
    lateralidad.configurar(lateralidad.POR_LADO)
    assert serie("Single Arm Cable Row", 24).reps_lado == 24
    lateralidad.configurar(lateralidad.SUMA)
    print('con reps_unilaterales = "por_lado" las series se leen tal cual')


# ---------------------------------------------------------------- 1RM

def test_epley_cuenta_por_lado():
    lateralidad.configurar(lateralidad.SUMA)
    # 12 por brazo entran de sobra en el rango de la formula: antes salia None
    assert serie("Jalon Unilateral Maquina", 24, peso=25).e1rm_kg == 35.0
    # y esta ya no se infla: 30 x (1 + 6/30), no 30 x (1 + 12/30)
    assert serie("Single Arm Cable Row", 12, peso=30).e1rm_kg == 36.0
    # por encima de 12 POR LADO sigue sin estimar nada
    assert serie("Single Arm Cable Row", 26, peso=30).e1rm_kg is None
    print("1RM estimado: 25x24 -> 35.0 kg (antes nada), 30x12 -> 36.0 (antes 42.0)")


def test_el_volumen_no_cambia():
    lateralidad.configurar(lateralidad.SUMA)
    # seis por brazo a 10 kg son los mismos kilos movidos que doce a 10 kg
    assert serie("Single Arm Cable Row", 12).volume_kg == 120.0
    assert serie("Lateral Raise (Dumbbell)", 12).volume_kg == 120.0
    print("el volumen sale igual con las dos costumbres")


# ---------------------------------------------------------------- progresion

def test_la_progresion_va_por_lado():
    # una repeticion mas, pero con cada brazo
    assert _siguiente([{"w": 25, "r": 12}], unilateral=True)["r"] == 14
    # el tope son 24 anotadas, no 12
    paso = _siguiente([{"w": 25, "r": 22}], unilateral=True)
    assert paso["sube"] == "reps" and paso["r"] == 24
    # 23 son 12 y 11: apunta a 24, no a 25 (que serian 13 con un brazo)
    assert _siguiente([{"w": 25, "r": 23}], unilateral=True)["r"] == 24
    # y al subir peso se vuelve a 8 por brazo
    paso = _siguiente([{"w": 25, "r": 24}], unilateral=True)
    assert paso["sube"] == "peso" and paso["w"] == 27.5 and paso["r"] == 16
    print("unilateral: 12 -> 14 -> ... -> 24 -> 27.5 kg x 16 (8 por brazo)")


def test_el_bilateral_sigue_como_estaba():
    assert _siguiente([{"w": 60, "r": 10}])["r"] == 11
    assert _siguiente([{"w": 60, "r": 12}]) == {
        "w": 62.5, "r": 8, "sube": "peso", "de": "60×12"}
    print("bilateral: 10 -> 11 -> ... -> 12 -> 62.5 kg x 8, sin cambios")


if __name__ == "__main__":
    for nombre, fn in sorted(globals().items()):
        if nombre.startswith("test_"):
            fn()
    print("\nOK · los unilaterales cuentan por lado")
