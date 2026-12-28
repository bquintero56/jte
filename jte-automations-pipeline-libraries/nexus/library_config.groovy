// Librería nexus (lado CI, config del MICRO): sube el artefacto compilado a un repositorio RAW (hosted) de Nexus.
// Se usa en uat: el artefacto que se probó en UAT queda guardado para desplegarlo en producción sin volver a compilar.
//   URL de Nexus : propiedad de carpeta NEXUS_URL (ej. https://nexus.empresa.com, sin / final); url en la config solo como excepción
//   Credencial   : Username with password con permiso de escritura en el repositorio (default 'nexus-credentials')
//   Ruta         : <NEXUS_URL>/repository/<repository>/<path_template>/<archivo>
//                  path_template por defecto = {appcode}/{pais}/{component}/{environment}/{commit} (pais, appcode y ambiente salen del job)
// component_name / component_packaging: si no van en este bloque se toman de los keywords de la config.
// Repo público: en la config del repo van valores de ejemplo; los reales solo en la copia de Jenkins.
fields {
    required {
        repository = String                     // nombre del repositorio RAW hosted en Nexus (ej. 'jboss-components')
    }
    optional {
        url                         = String    // solo como excepción (por defecto: propiedad de carpeta NEXUS_URL)
        credentials_id              = String    // credencial Username with password de Nexus (default 'nexus-credentials')
        path_template               = String    // ruta dentro del repositorio (default '{appcode}/{pais}/{component}/{environment}/{commit}')
        component_name              = String    // nombre del componente (default: keyword component_name)
        component_packaging         = String    // war, ear, jar... (default: keyword component_packaging)
        artifact_workspace_location = String    // carpeta del artefacto en el workspace (default 'target')
        skip_ssl_verification       = Boolean   // true = curl -k (Nexus con certificado no confiable). Default false
    }
}
