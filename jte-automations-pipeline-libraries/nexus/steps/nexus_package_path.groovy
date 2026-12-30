// Arma la ruta en Nexus del paquete de producción de un change. La usan check_production_package y publish_artifact_to_nexus.
//   URL de la carpeta: <NEXUS_URL>/repository/<repository>/<path_template>
//   path_template default '{pais}/{appcode}/{component}/prod/{change}'  →  ej. mexico/APP01/Test-Java/prod/change324234
//     {pais}, {appcode}: del job (<pais>/<appcode>/<micro>/<ambiente>); {component}: component_name; {change}: el del MR (minúsculas)
// Devuelve [folder_url: URL de la carpeta, folder: ruta dentro del repositorio, component: nombre, packaging: war/ear/jar...].
Map call(String change) {
    def nexus_url     = String.valueOf(config.url ?: env.NEXUS_URL ?: '').trim().replaceFirst(/\/+$/, '')
    def repository    = String.valueOf(config.repository ?: '').trim().replaceAll(/^\/+|\/+$/, '')
    def path_template = String.valueOf(config.path_template ?: '{pais}/{appcode}/{component}/prod/{change}').trim()
    def change_name   = String.valueOf(change ?: '').trim().toLowerCase()

    // Nombre y empaquetado: del bloque nexus o de los keywords de la config
    def name = String.valueOf(config.component_name ?: '').trim()
    if (!name) {
        try { name = String.valueOf(component_name).trim() } catch (MissingPropertyException e) { name = '' }
    }
    def packaging = String.valueOf(config.component_packaging ?: '').trim()
    if (!packaging) {
        try { packaging = String.valueOf(component_packaging).trim() } catch (MissingPropertyException e) { packaging = '' }
    }

    // Validaciones
    if (!nexus_url || !nexus_url.matches('https?://.+')) {
        error('[ERROR]: ❌ Falta la propiedad de carpeta NEXUS_URL (ej. https://nexus.empresa.com/nexus) en la carpeta de Jenkins (o nexus.url en la config).')
    }
    if (!repository || !repository.matches('[A-Za-z0-9._-]+')) {
        error("[ERROR]: ❌ nexus.repository no válido: '${repository}' (nombre del repositorio RAW de Nexus).")
    }
    if (!name || !name.matches('[A-Za-z0-9._-]+')) {
        error("[ERROR]: ❌ Falta o no es válido component_name: '${name}' (en nexus o en keywords de la config).")
    }
    if (!packaging || !packaging.matches('[A-Za-z0-9]+')) {
        error("[ERROR]: ❌ Falta o no es válido component_packaging: '${packaging}' (war, ear, jar...).")
    }
    if (!change_name.matches('change[0-9]+')) {
        error("[ERROR]: ❌ Change no válido: '${change}' (debe ser change + números, ej. change324234).")
    }

    // Variables de la ruta: del job <pais>/<appcode>/<micro>/<ambiente>
    def job_parts = (env.JOB_NAME ?: '').split('/')
    def values = [
        pais       : job_parts.length >= 4 ? job_parts[0] : '',
        appcode    : job_parts.length >= 4 ? job_parts[1] : '',
        component  : name,
        environment: job_parts.length >= 1 ? job_parts[job_parts.length - 1] : '',
        change     : change_name,
    ]

    def folder = path_template
    values.each { key, value ->
        if (folder.contains("{${key}}")) {
            if (!value) {
                error("[ERROR]: ❌ No se pudo obtener {${key}} para la ruta de Nexus desde el job '${env.JOB_NAME}' (se espera <pais>/<appcode>/<micro>/<ambiente>).")
            }
            folder = folder.replace("{${key}}", String.valueOf(value))
        }
    }
    folder = folder.replaceAll(/^\/+|\/+$/, '').replaceAll(/\/+/, '/')
    if (folder.contains('{') || !folder.matches('[A-Za-z0-9._/-]+') || folder.contains('..')) {
        error("[ERROR]: ❌ Ruta de Nexus no válida: '${folder}' (revisa nexus.path_template; variables: {pais}, {appcode}, {component}, {environment}, {change}).")
    }

    return [folder_url: "${nexus_url}/repository/${repository}/${folder}", folder: folder, component: name, packaging: packaging]
}
