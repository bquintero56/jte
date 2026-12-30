// Revisa si ya existe en Nexus el paquete de producción de un change (carpeta <...>/prod/<change>/).
//   Lo sabe por el archivo commit.txt que publish_artifact_to_nexus sube DESPUÉS del artefacto: si está, el paquete está completo.
//   commit.txt tiene el commit con que se compiló el paquete.
// Devuelve [exists: true/false, commit: commit del paquete ('' si no existe), folder_url: URL de la carpeta].
// Error (❌) si Nexus rechaza la credencial o no responde: no se puede decidir si hay que compilar.
Map call(String change) {
    def package_path   = nexus_package_path(change)
    def folder_url     = package_path.folder_url
    def credentials_id = String.valueOf(config.credentials_id ?: 'nexus-credentials').trim()
    def curl_insecure  = config.skip_ssl_verification == true ? '-k ' : ''

    println("[INFO]: Buscando el paquete del change en Nexus: ${folder_url}/")

    def result = ''
    withCredentials([usernamePassword(credentialsId: credentials_id,
                                      usernameVariable: 'NEXUS_USER',
                                      passwordVariable: 'NEXUS_PASSWORD')]) {
        // Primera línea: código HTTP; resto: contenido de commit.txt
        result = sh(script: """#!/bin/sh
code=\$(curl ${curl_insecure}-s -o nexus-commit.txt -w '%{http_code}' -u "\$NEXUS_USER:\$NEXUS_PASSWORD" '${folder_url}/commit.txt' || true)
echo "\$code"
[ "\$code" = "200" ] && head -c 100 nexus-commit.txt
rm -f nexus-commit.txt""", returnStdout: true).trim()
    }

    def lines = result.split('\n')
    def code  = lines[0].trim()

    if (code == '200') {
        def commit = lines.length > 1 ? lines[1].trim() : ''
        println("[INFO]: El paquete ya existe en Nexus (compilado con el commit ${commit ?: 'desconocido'})")
        return [exists: true, commit: commit, folder_url: folder_url]
    }
    if (code == '404') {
        println("[INFO]: El paquete del change no existe en Nexus: hay que compilarlo")
        return [exists: false, commit: '', folder_url: folder_url]
    }
    if (code == '401' || code == '403') {
        error("[ERROR]: ❌ Nexus rechazó la credencial '${credentials_id}' (HTTP ${code}): revisa usuario, clave y permisos de lectura sobre el repositorio.")
    }
    error("[ERROR]: ❌ No se pudo consultar Nexus (HTTP ${code ?: 'sin respuesta'}) en ${folder_url}: revisa NEXUS_URL, el repositorio o la red " +
          "(si es el certificado: nexus.skip_ssl_verification = true).")
}
