// Deja un comentario en un Merge Request de GitLab (no lo cierra ni cambia nada más).
//   API      : <GITLAB_URL>/api/v4/projects/<project_id>/merge_requests/<mr_iid>/notes (GITLAB_URL = propiedad de carpeta)
//   Token    : credencial "Secret text" con token de GitLab (scope api): config.api_token_credential,
//              default 'gitlab-api-close-merge-request' (la misma del validador de MR)
// Nunca hace fallar el build: si GitLab no responde deja [WARN] + UNSTABLE y devuelve false.
Boolean call(String project_id, String mr_iid, String comment) {
    def server        = String.valueOf(env.GITLAB_URL ?: '').trim().replaceFirst(/\/+$/, '')
    def project       = String.valueOf(project_id ?: '').trim()
    def iid           = String.valueOf(mr_iid ?: '').trim()
    def credential_id = String.valueOf(config.api_token_credential ?: 'gitlab-api-close-merge-request').trim()

    if (!server || !project.matches('[0-9]+') || !iid.matches('[0-9]+')) {
        unstable("[WARN]: ⚠️ No se pudo comentar el MR: falta GITLAB_URL (propiedad de carpeta) o los datos del MR (proyecto '${project}', MR '${iid}').")
        return false
    }

    def api = "${server}/api/v4/projects/${project}/merge_requests/${iid}/notes"
    println("[INFO]: Comentando el MR !${iid} (proyecto ${project})")

    def code = ''
    withCredentials([string(credentialsId: credential_id, variable: 'GITLAB_API_TOKEN')]) {
        withEnv(["MR_NOTES_API=${api}", "MR_COMMENT=${comment}"]) {
            // Token como variable del SHELL: no se interpola en Groovy ni queda en el log
            code = sh(script: '''#!/bin/sh
curl -sS -o /dev/null -w "%{http_code}" -X POST -H "PRIVATE-TOKEN: $GITLAB_API_TOKEN" \\
     --data-urlencode "body=$MR_COMMENT" "$MR_NOTES_API" || true''', returnStdout: true).trim()
        }
    }

    if (!(code in ['200', '201'])) {
        unstable("[WARN]: ⚠️ No se pudo comentar el MR !${iid} (HTTP ${code ?: 'sin respuesta'}). 401 = token inválido; 403 = token sin scope 'api'. Credencial: '${credential_id}'.")
        return false
    }
    println("[INFO]: ✅ Comentario agregado en el MR !${iid}")
    return true
}
