// Librería nexus (lado CI, config del MICRO): paquete de PRODUCCIÓN en un repositorio RAW (hosted) de Nexus.
// La usa el job uat en modo Merge Request (MR uat → main con título change<números>): compila y sube el paquete del change.
// Producción (job main) no compila: instala ese paquete.
//   URL de Nexus : propiedad de carpeta NEXUS_URL (ej. https://nexus.empresa.com/nexus, sin / final); url en la config solo como excepción
//   Credencial   : Username with password con permiso de lectura y escritura en el repositorio (default 'nexus-credentials')
//   Ruta         : <NEXUS_URL>/repository/<repository>/<path_template>/<archivo> + commit.txt
//                  path_template por defecto = {pais}/{appcode}/{component}/prod/{change} (pais y appcode salen del job)
// Steps: nexus_package_path (ruta), check_production_package (¿ya existe?), publish_artifact_to_nexus (subida).
// component_name / component_packaging: si no van en este bloque se toman de los keywords de la config.
// Repo público: en la config del repo van valores de ejemplo; los reales solo en la copia de Jenkins.
fields {
    required {
        repository = String                     // nombre del repositorio RAW hosted en Nexus (ej. 'jenkins')
    }
    optional {
        url                         = String    // solo como excepción (por defecto: propiedad de carpeta NEXUS_URL)
        credentials_id              = String    // credencial Username with password de Nexus (default 'nexus-credentials')
        path_template               = String    // ruta dentro del repositorio (default '{pais}/{appcode}/{component}/prod/{change}')
        component_name              = String    // nombre del componente (default: keyword component_name)
        component_packaging         = String    // war, ear, jar... (default: keyword component_packaging)
        artifact_workspace_location = String    // carpeta del artefacto en el workspace (default 'target')
        skip_ssl_verification       = Boolean   // true = curl -k (Nexus con certificado no confiable). Default false
    }
}
