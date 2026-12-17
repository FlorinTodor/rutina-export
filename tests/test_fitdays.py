"""El export de FitDays se lee bien, y si cambia de forma no se inventa nada.

FitDays 2.0 cambio el fichero entero: otras cabeceras, otro orden y otro
formato, con el mismo nombre. El importador no reconocia la fecha y pasaba a
leer por posicion, que habria metido cada metrica en la columna de al lado.
"""

import sys
import tempfile
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from openpyxl import Workbook

from rutina.sources.fitdays_export import load

V2 = ["Tiempo", "Peso", "IMC", "Grasa corporal", "masa grasa", "ritmo muscular",
      "masa muscular", "Músculo esquelético", "Masa ósea", "Proteína", "Masa proteica",
      "Agua Corporal", "Peso del agua", "Grasa subcutánea", "Grasa visceral",
      "Edad del cuerpo", "WHR", "TMB", "Peso corporal libre de grasa",
      "Peso corporal ideal", "Nivel de obesidad", "Tipo de cuerpo"]


def fila(cuando, peso, grasa="20.0%"):
    resto = ["16.0kg", "75.0%", "60.1kg", "50.2%", "3.3kg", "18.1%", "14.5kg",
             "57.3%", "45.8kg", "17.4%", "9.5", "30", "--", "1753kcal", "64.0kg",
             "70.0kg", "Estándar", "--"]
    if grasa == "--":
        resto = ["--"] * len(resto)
    return [cuando, peso, "24.7", grasa, *resto]


def leer(filas):
    # con el nombre .csv, que es como llega del movil
    with tempfile.TemporaryDirectory() as d:
        ruta = Path(d) / "fitdays.csv"
        wb = Workbook()
        for f in filas:
            wb.active.append(f)
        with ruta.open("wb") as fh:
            wb.save(fh)
        return load(ruta)


def main():
    # cada metrica en su sitio
    m, = leer([V2, fila("05/03/2026 08:15", "80.1kg")])
    esperado = dict(measured_at=datetime(2026, 3, 5, 8, 15), weight_kg=80.1, bmi=24.7,
                    fat_percent=20.0, muscle_mass_kg=60.1, skeletal_muscle_percent=50.2,
                    bone_mass_kg=3.3, protein_percent=18.1, water_percent=57.3,
                    subcutaneous_fat_percent=17.4, visceral_fat=9.5, body_age=30.0,
                    bmr_kcal=1753.0, fat_mass_kg=16.02, lean_mass_kg=64.08)
    mal = {k: (getattr(m, k), v) for k, v in esperado.items() if getattr(m, k) != v}
    assert not mal, f"(leido, esperado): {mal}"
    print("FitDays 2.0: las 15 columnas que usamos, en su sitio")

    # dos pesajes en el mismo minuto, el primero sin grasa: vale el segundo.
    # La 2.0 escribe del mas nuevo al mas antiguo.
    ms = leer([V2, fila("06/03/2026 08:00", "80.3kg"),
                   fila("05/03/2026 08:15", "80.1kg"),
                   fila("05/03/2026 08:15", "80.6kg", "--")])
    assert [x.weight_kg for x in ms] == [80.1, 80.3], [x.weight_kg for x in ms]
    assert ms[0].fat_percent == 20.0
    print("Dos pesajes en el mismo minuto: gana el ultimo, venga como venga ordenado")

    # otra tabla desconocida: se para, no adivina
    try:
        leer([["Moment", *V2[1:]], fila("05/03/2026 08:15", "80.1kg")])
    except ValueError as e:
        assert "cambiado el formato" in str(e)
        print("Cabeceras desconocidas: avisa y no importa nada")
    else:
        raise AssertionError("importo una tabla que no entiende")

    print("\nOK · el export de FitDays se lee bien")


if __name__ == "__main__":
    main()
