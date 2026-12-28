// Sube el artefacto compilado (único *.<component_packaging> en <artifact_workspace_location>) a un repositorio RAW de Nexus.
//   Destino : <NEXUS_URL>/repository/<repository>/<path_template>/<archivo>
//             path_template default '{appcode}/{pais}/{component}/{environment}/{commit}'
//             ej. .../repository/jenkins/APP01/mexico/Test-Java/uat/1a2b3c4d/Test-Java-1.0.0.war
//             {pais}, {appcode}, {environment}: del job (<pais>/<appcode>/<micro>/<ambiente>); {component}: component_name;
//             {commit}: commit corto (8). Con el commit, producción puede tomar el artefacto exacto que se probó en UAT.
//   Commit  : el que clonó checkout_code (env.GITLAB_STATUS_COMMIT) o, si no está, git rev-parse HEAD del workspace
//   Subida  : curl --upload-file (HTTP PUT) con la credencial config.credentials_id (default 'nexus-credentials');
//             usuario y clave como variables del SHELL, nunca en Groovy ni en el log
//   Si el archivo YA EXISTE en Nexus (mismo commit) no se vuelve a subir: se conserva el que se subió primero.
// Devuelve la URL del artefacto en Nexus (también queda en env.NEXUS_ARTIFACT_URL).
String call() {
    // --- Valores ---
    def nexus_url      = String.valueOf(config.url ?: env.NEXUS_URL ?: '').trim().replaceFirst(/\/+$/, '')
    def repository     = String.valueOf(config.repository ?: '').trim().replaceAll(/^\/+|\/+$/, '')
    def credentials_id = String.valueOf(config.credentials_id ?: 'nexus-credentials').trim()
    def location       = String.valueOf(config.artifact_workspace_location ?: 'target').trim().replaceFirst(/\/+$/, '')
    def curl_insecure  = config.skip_ssl_verification == true ? '-k ' : ''

    // Nombre y empaquetado: del bloque nexus o de los keywords de la config
    def name = String.valueOf(config.component_name ?: '').trim()
    if (!name) {
        try { name = String.valueOf(component_name).trim() } catch (MissingPropertyException e) { name = '' }
    }
    def packaging = String.valueOf(config.component_packaging ?: '').trim()
    if (!packaging) {
        try { packaging = String.valueOf(component_packaging).trim() } catch (MissingPropertyException e) { packaging = '' }
    }

    // Valores de la ruta, desde el job: <pais>/<appcode>/<micro>/<ambiente> (ej. mexico/APP01/Test-Java/uat)
    def job_parts     = (env.JOB_NAME ?: '').split('/')
    def path_template = String.valueOf(config.path_template ?: '{appcode}/{pais}/{component}/{environment}/{commit}').trim()
    def path_values   = [
        pais       : job_parts.length >= 4 ? job_parts[0] : '',
        appcode    : job_parts.length >= 4 ? job_parts[1] : '',
        component  : name,
        environment: job_parts.length >= 1 ? job_parts[job_parts.length - 1] : '',
    ]

    // --- Validaciones ---
    if (!nexus_url || !nexus_url.matches('https?://.+')) {
        error('[ERROR]: ❌ Falta la propiedad de carpeta NEXUS_URL (ej. https://nexus.empresa.com) en la carpeta de Jenkins (o nexus.url en la config).')
    }
    if (!repository || !repository.matches('[A-Za-z0-9._-]+')) {
        error("[ERROR]: ❌ nexus.repository no válido: '${repository}' (nombre del repositorio RAW de Nexus, ej. 'jboss-components').")
    }
    if (!name || !name.matches('[A-Za-z0-9._-]+')) {
        error("[ERROR]: ❌ Falta o no es válido component_name: '${name}' (en nexus o en keywords de la config).")
    }
    if (!packaging || !packaging.matches('[A-Za-z0-9]+')) {
        error("[ERROR]: ❌ Falta o no es válido component_packaging: '${packaging}' (war, ear, jar...).")
    }
    if (!path_template.contains('{commit}')) {
        println("[WARN]: ⚠️ nexus.path_template no tiene {commit}: cada build usa la misma ruta (el repositorio debe permitir redeploy).")
    }

    try {
        // --- 1. Artefacto (debe haber exactamente uno) ---
        println("[INFO]: Buscando el artefacto *.${packaging} en ${location}")
        def found = sh(script: """#!/bin/sh
find '${location}' -maxdepth 1 -type f -name '*.${packaging}' -exec basename {} \\;""", returnStdout: true).trim()

        if (!found) {
            error("[ERROR]: ❌ No se encontró ningún archivo *.${packaging} en ${location}. ¿Se ejecutó el build?")
        }
        if (found.contains('\n')) {
            error("[ERROR]: ❌ Hay más de un archivo *.${packaging} en ${location}; no se sabe cuál subir:\n${found}")
        }
        def artifact_name = found
        if (!artifact_name.matches('[A-Za-z0-9._-]+')) {
            error("[ERROR]: ❌ Nombre de artefacto no válido para la URL de Nexus: '${artifact_name}'.")
        }

        // --- 2. Commit ---
        def commit = String.valueOf(env.GITLAB_STATUS_COMMIT ?: '').trim()
        if (!commit) {
            commit = sh(script: """#!/bin/sh
git rev-parse HEAD 2>/dev/null || true""", returnStdout: true).trim()
        }
        if (!commit.matches('[0-9a-f]{8,40}')) {
            error("[ERROR]: ❌ No se pudo obtener el commit del código ('${commit}'). ¿Se ejecutó checkout_code antes?")
        }
        def commit_short = commit.substring(0, 8)

        // --- 3. Destino ---
        path_values.commit = commit_short
        def folder = path_template
        path_values.each { key, value ->
            if (folder.contains("{${key}}")) {
                if (!value) {
                    error("[ERROR]: ❌ No se pudo obtener {${key}} para la ruta de Nexus desde el job '${env.JOB_NAME}' (se espera <pais>/<appcode>/<micro>/<ambiente>).")
                }
                folder = folder.replace("{${key}}", String.valueOf(value))
            }
        }
        folder = folder.replaceAll(/^\/+|\/+$/, '').replaceAll(/\/+/, '/')
        if (folder.contains('{') || !folder.matches('[A-Za-z0-9._/-]*') || folder.contains('..')) {
            error("[ERROR]: ❌ Ruta de Nexus no válida: '${folder}' (revisa nexus.path_template; variables: {appcode}, {pais}, {component}, {environment}, {commit}).")
        }
        def remote_path  = [folder, artifact_name].findAll { it }.join('/')
        def artifact_url = "${nexus_url}/repository/${repository}/${remote_path}"
        println("[INFO]: Artefacto: ${location}/${artifact_name} (commit ${commit_short})")
        println("[INFO]: Destino en Nexus: ${artifact_url}")

        def already_published = false
        withCredentials([usernamePassword(credentialsId: credentials_id,
                                          usernameVariable: 'NEXUS_USER',
                                          passwordVariable: 'NEXUS_PASSWORD')]) {
            // --- 4. ¿Ya existe? (mismo commit ya subido) ---
            def head_code = sh(script: """#!/bin/sh
curl ${curl_insecure}-s -o /dev/null -w '%{http_code}' --head -u "\$NEXUS_USER:\$NEXUS_PASSWORD" '${artifact_url}' || true""",
                               returnStdout: true).trim()

            if (head_code == '200') {
                println("[INFO]: ✅ ${artifact_name} ya estaba en Nexus para el commit ${commit_short}: no se vuelve a subir")
                already_published = true
                return
            }
            if (head_code == '401' || head_code == '403') {
                error("[ERROR]: ❌ Nexus rechazó la credencial '${credentials_id}' (HTTP ${head_code}): revisa usuario, clave y permisos sobre '${repository}'.")
            }
            if (head_code != '404') {
                println("[WARN]: ⚠️ No se pudo comprobar si el artefacto ya existe (HTTP ${head_code ?: 'sin respuesta'}); se intenta subir.")
            }

            // --- 5. Subida (PUT) ---
            println("[INFO]: Comando enviado: curl ${curl_insecure}-s -u ***:*** --upload-file '${location}/${artifact_name}' '${artifact_url}'")
            def upload_code = sh(script: """#!/bin/sh
curl ${curl_insecure}-sS -o nexus-upload-response.txt -w '%{http_code}' -u "\$NEXUS_USER:\$NEXUS_PASSWORD" \\
     --upload-file '${location}/${artifact_name}' '${artifact_url}' || true""",
                                 returnStdout: true).trim()

            if (!(upload_code in ['200', '201', '204'])) {
                def response = sh(script: """#!/bin/sh
head -c 1000 nexus-upload-response.txt 2>/dev/null || true""", returnStdout: true).trim()
                def hint = [
                    '000': 'no hubo conexión con Nexus (URL, red, proxy o certificado: probar skip_ssl_verification = true)',
                    '400': 'el repositorio no permite sobrescribir o no es de tipo RAW hosted',
                    '401': 'usuario o clave inválidos',
                    '403': 'el usuario no tiene permiso de escritura en el repositorio',
                    '404': 'no existe el repositorio en Nexus',
                ][upload_code] ?: 'ver la respuesta de Nexus'
                error("[ERROR]: ❌ No se pudo subir ${artifact_name} a Nexus (HTTP ${upload_code ?: 'sin respuesta'}: ${hint}).${response ? '\n' + response : ''}")
            }
        }

        env.NEXUS_ARTIFACT_URL = artifact_url
        if (!already_published) {
            println("[INFO]: ✅ ${artifact_name} publicado en Nexus: ${artifact_url}")
        }
        return artifact_url
    }
    catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
        throw e
    }
    catch (Exception e) {
        error("${e.message ?: e.toString()}")
    }
    finally {
        sh(script: '''#!/bin/sh
rm -f nexus-upload-response.txt''')
    }
}
