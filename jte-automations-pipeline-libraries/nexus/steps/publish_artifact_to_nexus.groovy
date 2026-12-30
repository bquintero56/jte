// Sube a Nexus (repositorio RAW) el paquete de producción de un change: el artefacto compilado y un commit.txt.
//   Destino : <NEXUS_URL>/repository/<repository>/<path_template>/  (ruta: ver nexus_package_path)
//             ej. .../repository/jenkins/mexico/APP01/Test-Java/prod/change324234/Test-Java-1.0.0.war
//                 .../repository/jenkins/mexico/APP01/Test-Java/prod/change324234/commit.txt
//   Artefacto: único *.<component_packaging> en <artifact_workspace_location> (default 'target')
//   commit.txt: commit con que se compiló; se sube AL FINAL: si existe, el paquete está completo (check_production_package lo usa)
//   Subida  : curl --upload-file (HTTP PUT) con la credencial config.credentials_id (default 'nexus-credentials');
//             usuario y clave como variables del SHELL, nunca en Groovy ni en el log
// Lo llama el job uat en modo Merge Request (parámetro CHANGE), solo si check_production_package dijo que el paquete no existe.
// Devuelve la URL del artefacto en Nexus (también queda en env.NEXUS_ARTIFACT_URL).
String call(String change, String commit) {
    def package_path   = nexus_package_path(change)
    def folder_url     = package_path.folder_url
    def packaging      = package_path.packaging
    def credentials_id = String.valueOf(config.credentials_id ?: 'nexus-credentials').trim()
    def location       = String.valueOf(config.artifact_workspace_location ?: 'target').trim().replaceFirst(/\/+$/, '')
    def curl_insecure  = config.skip_ssl_verification == true ? '-k ' : ''
    def commit_id      = String.valueOf(commit ?: '').trim()

    if (!commit_id.matches('[0-9a-f]{8,40}')) {
        error("[ERROR]: ❌ Commit no válido para el paquete: '${commit_id}'. ¿Se ejecutó checkout_code antes?")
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

        def artifact_url = "${folder_url}/${artifact_name}"
        println("[INFO]: Artefacto: ${location}/${artifact_name} (commit ${commit_id})")
        println("[INFO]: Destino en Nexus: ${artifact_url}")

        writeFile(file: 'nexus-commit.txt', text: commit_id + '\n')

        withCredentials([usernamePassword(credentialsId: credentials_id,
                                          usernameVariable: 'NEXUS_USER',
                                          passwordVariable: 'NEXUS_PASSWORD')]) {
            // --- 2. Artefacto y, al final, commit.txt ---
            [[local: "${location}/${artifact_name}", remote: artifact_url],
             [local: 'nexus-commit.txt',             remote: "${folder_url}/commit.txt"]].each { upload ->
                println("[INFO]: Comando enviado: curl ${curl_insecure}-s -u ***:*** --upload-file '${upload.local}' '${upload.remote}'")
                def code = sh(script: """#!/bin/sh
curl ${curl_insecure}-sS -o nexus-upload-response.txt -w '%{http_code}' -u "\$NEXUS_USER:\$NEXUS_PASSWORD" \\
     --upload-file '${upload.local}' '${upload.remote}' || true""", returnStdout: true).trim()

                if (!(code in ['200', '201', '204'])) {
                    def response = sh(script: """#!/bin/sh
head -c 1000 nexus-upload-response.txt 2>/dev/null || true""", returnStdout: true).trim()
                    def hint = [
                        '000': 'no hubo conexión con Nexus (URL, red, proxy o certificado: probar skip_ssl_verification = true)',
                        '400': 'el archivo ya existe y el repositorio no permite sobrescribir, o no es de tipo RAW hosted',
                        '401': 'usuario o clave inválidos',
                        '403': 'el usuario no tiene permiso de escritura en el repositorio',
                        '404': 'no existe el repositorio en Nexus',
                    ][code] ?: 'ver la respuesta de Nexus'
                    error("[ERROR]: ❌ No se pudo subir ${upload.local} a Nexus (HTTP ${code ?: 'sin respuesta'}: ${hint}).${response ? '\n' + response : ''}")
                }
            }
        }

        env.NEXUS_ARTIFACT_URL = artifact_url
        println("[INFO]: ✅ Paquete de producción publicado en Nexus: ${artifact_url}")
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
rm -f nexus-upload-response.txt nexus-commit.txt''')
    }
}
