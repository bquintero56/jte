#!/usr/bin/env python3
"""
Crea en el repo de un componente de GitLab las ramas de ambiente main, uat, qa y dev (solo las que NO existen).

  Rama base (de dónde salen las ramas nuevas):
    - main si existe; si no, master. Si no hay ninguna de las dos → error (no se crea nada).
  Origen de cada rama nueva:
    - main : de master (solo si main no existe y master sí)
    - uat  : de la rama base
    - qa   : de la rama base
    - dev  : de develop si existe; si no, de la rama base
  Las ramas que YA EXISTEN no se tocan.

Uso (solo librería estándar de Python 3, sin pip install):
  1. Editar la CONFIGURACIÓN de abajo una sola vez (GITLAB_URL, GROUP, token, proxy).
  2. Ejecutar con el nombre del componente (= nombre del repo dentro de GROUP):
        python3 create_component_branches.py micro1 --dry-run      (solo muestra lo que haría, sin cambiar nada)
        python3 create_component_branches.py micro1
     Sin nombre, toma COMPONENT de abajo o lo pide al ejecutar.
     Token de GitLab (scope api, rol Developer o superior; Maintainer si hay reglas de ramas protegidas con comodín):
     campo GITLAB_API_TOKEN, variable de entorno con el mismo nombre, o se pide al ejecutar.
     Proxy: PROXY_URL abajo (o variable de entorno GITLAB_PROXY_URL); si pide usuario, variable de entorno PROXY_USER.

Repo público: NO hacer commit de este archivo con tokens ni URLs internas reales.
"""

import getpass
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

# ---------------------------------------------------------------------------------------------------------------------
# CONFIGURACIÓN (editar)
# ---------------------------------------------------------------------------------------------------------------------

# URL base de GitLab, INCLUYENDO la subruta si GitLab no está en la raíz del dominio (ej. 'https://servidor.ejemplo.com/gitlab')
GITLAB_URL = 'https://gitlab.ejemplo.com'

# Grupo donde está el componente (ruta de la URL sin GITLAB_URL, ej. 'pais/appcode')
GROUP = 'pais/appcode'

# Componente (= nombre del repo). Vacío = se pasa como argumento o se pide al ejecutar.
COMPONENT = ''

# Token de GitLab (scope api). Vacío = variable de entorno GITLAB_API_TOKEN o se pide al ejecutar.
# ⚠️ Si lo escribes aquí, NO hagas commit de este archivo con el valor: el repo es público.
GITLAB_API_TOKEN = ''

# Proxy para llegar a GitLab (ej. 'http://proxy.empresa.com:8080'), SIN usuario ni clave. Vacío = HTTPS_PROXY del entorno o sin proxy.
PROXY_URL = ''

# Ramas a crear, en este orden (main primero: las demás salen de ella)
BRANCHES = ['main', 'uat', 'qa', 'dev']

# Ramas base posibles, en orden de preferencia
BASE_BRANCHES = ['main', 'master']

# Origen especial: rama nueva → rama de la que sale si existe (si no, de la rama base)
PREFERRED_SOURCE = {
    'dev': 'develop',
}

# ---------------------------------------------------------------------------------------------------------------------

OPENER = None
API_TOKEN = ''


def build_opener():
    """Cliente HTTP: con PROXY_URL (y usuario/clave si PROXY_USER está definido) o, si está vacío, con el proxy del entorno."""
    proxy_url = (os.environ.get('GITLAB_PROXY_URL') or PROXY_URL).strip()
    if not proxy_url:
        env_proxy = urllib.request.getproxies().get('https')
        print(f'[INFO]: Proxy: {"del entorno (HTTPS_PROXY)" if env_proxy else "sin proxy"}')
        return urllib.request.build_opener()

    parsed = urllib.parse.urlparse(proxy_url)
    if parsed.scheme not in ('http', 'https') or not parsed.hostname:
        sys.exit(f'[ERROR]: ❌ PROXY_URL no válida (ej. http://proxy.empresa.com:8080): {proxy_url}')
    if parsed.username:
        sys.exit('[ERROR]: ❌ No pongas usuario ni clave en PROXY_URL: usa la variable de entorno PROXY_USER (la clave se pide al ejecutar).')

    proxy_user = os.environ.get('PROXY_USER', '').strip()
    if proxy_user:
        proxy_password = os.environ.get('PROXY_PASSWORD') or getpass.getpass(f'Clave del proxy para {proxy_user}: ')
        credentials = f'{urllib.parse.quote(proxy_user, safe="")}:{urllib.parse.quote(proxy_password, safe="")}@'
        proxy_with_auth = f'{parsed.scheme}://{credentials}{parsed.netloc}'
    else:
        proxy_with_auth = proxy_url

    print(f'[INFO]: Proxy: {parsed.scheme}://{parsed.netloc}{" (con usuario " + proxy_user + ")" if proxy_user else ""}')
    return urllib.request.build_opener(urllib.request.ProxyHandler({'http': proxy_with_auth, 'https': proxy_with_auth}))


def gitlab(method, url):
    """Llama a la API de GitLab y devuelve el JSON, o None si responde 404. Lanza RuntimeError si falla."""
    request = urllib.request.Request(url, headers={'PRIVATE-TOKEN': API_TOKEN}, method=method)
    try:
        with OPENER.open(request, timeout=30) as response:
            text = response.read().decode('utf-8')
            return json.loads(text) if text else {}
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        message = error.read().decode('utf-8', errors='replace')[:500]
        raise RuntimeError(f'HTTP {error.code} en {method} {url.split("?")[0]}: {message}') from None
    except urllib.error.URLError as error:
        raise RuntimeError(f'No se pudo conectar a {url.split("?")[0]}: {error.reason}') from None


def read_component():
    args = [arg for arg in sys.argv[1:] if not arg.startswith('--')]
    component = (args[0] if args else COMPONENT or input('Nombre del componente (= nombre del repo): ')).strip().strip('/')
    if component.endswith('.git'):
        component = component[:-4]
    if not component or '/' in component or ' ' in component:
        sys.exit(f'[ERROR]: ❌ Nombre de componente no válido: \'{component}\' (solo el nombre del repo, el grupo va en GROUP).')
    return component


def main():
    global OPENER, API_TOKEN
    dry_run = '--dry-run' in sys.argv[1:]
    component = read_component()

    group = GROUP.strip().strip('/')
    if not group:
        sys.exit('[ERROR]: ❌ GROUP está vacío (ej. \'pais/appcode\').')

    API_TOKEN = (GITLAB_API_TOKEN or os.environ.get('GITLAB_API_TOKEN') or getpass.getpass('Token de GitLab (scope api): ')).strip()
    if not API_TOKEN:
        sys.exit('[ERROR]: ❌ Falta el token de GitLab.')
    OPENER = build_opener()

    project = f'{group}/{component}'
    project_api = f'{GITLAB_URL.strip().rstrip("/")}/api/v4/projects/{urllib.parse.quote(project, safe="")}'
    branches_api = f'{project_api}/repository/branches'
    print(f'[INFO]: GitLab: {GITLAB_URL} | repo: {project}{" | DRY-RUN (no se cambia nada)" if dry_run else ""}')

    try:
        if gitlab('GET', project_api) is None:
            sys.exit(f'[ERROR]: ❌ No existe el repo {project} en GitLab (revisa GITLAB_URL, GROUP y el nombre).')

        # Ramas que existen (de las que interesan)
        wanted = set(BRANCHES) | set(BASE_BRANCHES) | set(PREFERRED_SOURCE.values())
        existing = {name for name in wanted if gitlab('GET', f'{branches_api}/{urllib.parse.quote(name, safe="")}') is not None}
        print(f'[INFO]: Ramas existentes: {", ".join(sorted(existing)) or "ninguna"}')

        base = next((name for name in BASE_BRANCHES if name in existing), None)
        if not base:
            sys.exit(f'[ERROR]: ❌ El repo no tiene ninguna rama base ({" ni ".join(BASE_BRANCHES)}): no se crea nada.')
        print(f'[INFO]: Rama base: {base}')

        created, skipped = [], []
        for branch in BRANCHES:
            if branch in existing:
                print(f'[INFO]: {branch}: ya existía (no se modificó)')
                skipped.append(branch)
                continue

            preferred = PREFERRED_SOURCE.get(branch)
            source = preferred if preferred in existing else base

            if dry_run:
                print(f'[INFO]: (dry-run) {branch}: se va a crear desde {source}')
            else:
                url = f'{branches_api}?branch={urllib.parse.quote(branch, safe="")}&ref={urllib.parse.quote(source, safe="")}'
                result = gitlab('POST', url)
                if result is None:
                    raise RuntimeError(f'GitLab respondió 404 al crear {branch} desde {source}')
                commit = (result.get('commit') or {}).get('short_id', '')
                print(f'[INFO]: ✅ {branch}: creada desde {source} (commit {commit})')
            created.append(branch)
            existing.add(branch)
    except RuntimeError as error:
        print(f'[ERROR]: ❌ {error}')
        print('[INFO]: 401 = token inválido; 403 = sin permiso para crear ramas; 400 = nombre de rama no válido o ya existe.')
        sys.exit(1)

    print(f'[INFO]: Resumen {project}: {"a crear" if dry_run else "creadas"} {", ".join(created) or "ninguna"}; '
          f'ya existían {", ".join(skipped) or "ninguna"}')


if __name__ == '__main__':
    main()
