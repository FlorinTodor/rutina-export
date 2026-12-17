#!/usr/bin/env python3
"""Trae el export de FitDays al PC y lo importa. Pensado para un cron.

Tiene que correr en el PC, no en GitHub Actions: la nube no puede hablar con
tu movil. Se ejecuta antes que el workflow para que este encuentre los datos
ya subidos al repositorio.

Este script NO pulsa botones. Se lo pide a la app del movil (android/), que es
la que sabe manejar FitDays, y recoge el fichero. Antes el recorrido estaba
escrito dos veces, aqui y en la app, y con cada cambio de FitDays habia que
arreglar los dos. Ademas, la 2.0 entrega el fichero por el menu de compartir,
donde salen contactos: dar ahi toques por coordenadas desde fuera es jugarsela.

Hace falta, por tanto, la app instalada y su servicio de accesibilidad activo.
"""

from __future__ import annotations

import argparse
import logging
import os
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import movil  # noqa: E402
from health_pull import ACTIVIDAD, PKG  # noqa: E402
from movil import Fallo, conectar, despertar  # noqa: E402

log = logging.getLogger("fitdays")

REMOTO = f"{movil.CARPETA}/FitdaysData_ultimo.xlsx"
ROOT = Path(__file__).resolve().parents[1]


def exportar(segundos: int = 150) -> None:
    """Pide el export a la app y espera a que deje el fichero."""
    activos = movil.shell("settings get secure enabled_accessibility_services")
    if f"{PKG}/" not in activos:
        raise Fallo("El servicio de accesibilidad de Rutina Export esta apagado. "
                    "Activalo en el movil: Ajustes > Accesibilidad > Apps instaladas.")

    # el de otra vez fuera, para no confundirlo con el que se pide ahora
    movil.borrar(REMOTO)
    desde = movil.shell("date +%s").strip()
    log.info("Pidiendo el export a la app; no toques el movil")
    movil.shell(f"am start -n {ACTIVIDAD} --ez fitdays true")

    limite = time.time() + segundos
    while time.time() < limite:
        time.sleep(2)
        registro = movil.adb("logcat", "-d", "-T", f"{desde}.000", "-s", "rutina").stdout
        for linea in registro.splitlines():
            if "FitDays FALLO" in linea or "no esta activo" in linea:
                raise Fallo("La app dice: " + linea.split(": ", 1)[-1])
        # la linea sale cuando el fichero ya esta cerrado, no a medio escribir
        if "FitDays: guardado" in registro and movil.existe(REMOTO):
            return
    raise Fallo(f"La app no dejo el export en {segundos}s. "
                "Para ver que paso:  adb logcat -d -s rutina")


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--host", default=os.environ.get("FITDAYS_ADB_HOST"),
                   help="ip:puerto del movil (por defecto FITDAYS_ADB_HOST)")
    p.add_argument("--no-push", action="store_true", help="no tocar git")
    p.add_argument("--conservar", action="store_true",
                   help="no borrar del movil el export ya importado")
    p.add_argument("--no-trigger", action="store_true",
                   help="no lanzar el workflow de GitHub al terminar")
    p.add_argument("-v", "--verbose", action="store_true")
    args = p.parse_args()

    logging.basicConfig(level=logging.DEBUG if args.verbose else logging.INFO,
                        format="%(asctime)s %(levelname).1s %(message)s",
                        datefmt="%H:%M:%S")
    try:
        serial = conectar(args.host)
        os.environ["ANDROID_SERIAL"] = serial
        log.info("Movil: %s", serial)

        despertar(os.environ.get("FITDAYS_PIN"))
        exportar()
        local = ROOT / "data" / "raw" / "fitdays_export.xlsx"
        remoto = REMOTO
        movil.traer(remoto, local)
        log.info("Traido %s (%d KB)", Path(remoto).name, local.stat().st_size // 1024)

        r = subprocess.run([sys.executable, "-m", "rutina", "import-fitdays",
                            str(local)],
                           cwd=ROOT, env={**os.environ, "PYTHONPATH": "src"},
                           capture_output=True, text=True)
        print(r.stdout.strip())
        if r.returncode:
            log.error("Dejo %s en el movil: el import fallo y el dato hace falta",
                      remoto)
            raise Fallo(f"El importador fallo: {r.stderr.strip()[:300]}")

        # Ya esta importado y guardado en el repositorio: se puede borrar del
        # movil. Solo este fichero, por su ruta exacta, y con la guardia de
        # movil.comprobar() de por medio.
        if args.conservar:
            log.info("Lo dejo en el movil: %s", remoto)
        else:
            movil.borrar(remoto)

        subido = False
        if not args.no_push:
            subido = movil.publicar(
                ["data/raw/body.jsonl"],
                f"fitdays: pesajes al {time.strftime('%Y-%m-%d %H:%M')}", ROOT)
        # El push ya dispara el workflow por si mismo (sync.yml escucha los
        # cambios en data/). Lanzarlo ADEMAS a mano encolaba una segunda
        # ejecucion que hacia el mismo trabajo sobre un checkout viejo y
        # terminaba con el push rechazado: el repositorio en rojo cada noche
        # sin que nada estuviera mal. Solo se dispara cuando no hubo push,
        # que es el caso que de verdad necesita el respaldo: sin datos nuevos
        # del movil no hay push, pero Hevy si puede tener entrenos que
        # sincronizar.
        if not args.no_trigger and not subido:
            movil.disparar_nube()
        return 0

    except (Fallo, subprocess.CalledProcessError) as e:
        log.error("%s", e)
        return 1


if __name__ == "__main__":
    sys.exit(main())
