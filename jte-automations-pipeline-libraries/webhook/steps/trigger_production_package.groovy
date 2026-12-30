// MR uat → main (ya validado por validate_merge_request): lanza el job uat del micro en modo MERGE REQUEST para que compile y suba
// a Nexus el paquete de producción del change.
//   Título del MR: debe EMPEZAR con change + números (ej. 'change324234' o 'CHANGE324234 nuevo reporte'); se usa en minúsculas.
//     Si no cumple: COMENTA el MR (no lo cierra) y no lanza nada.
//   Job: <country>/<appcode>/<repo>/uat (appcode y repo salen de la URL del repo del webhook), sin esperar.
//     Parámetros: BRANCH=uat, CHANGE, MR_IID, MR_PROJECT_ID, MR_COMMIT.
//     El job uat revisa si el paquete ya existe en Nexus (MR actualizado o relanzado): si existe no vuelve a compilar.
// API de GitLab (comentario): <GITLAB_URL>/api/v4 con config.api_token_credential (default 'gitlab-api-close-merge-request').
void call() {
    stage('Webhook: paquete de producción') {
        def title      = String.valueOf(env.gitlabMergeRequestTitle ?: '').trim()
        def project_id = String.valueOf(env.gitlabMergeRequestTargetProjectId ?: '').trim()
        def mr_iid     = String.valueOf(env.gitlabMergeRequestIid ?: '').trim()
        def commit     = String.valueOf(env.gitlabMergeRequestLastCommit ?: '').trim()

        // 1. Change del título (empieza con change + números, sin importar mayúsculas)
        def change = change_from_title(title)

        if (!change) {
            println("[WARN]: ⚠️ El título del MR !${mr_iid} ('${title}') no empieza con change + números: no se genera el paquete de producción.")
            def comment = "⚠️ **No se generó el paquete de producción**: el título del Merge Request debe empezar con el número de change " +
                          "(ej. `change324234`).\n\nTítulo actual: `${title}`\n\nCorrige el título del MR para que Jenkins genere el paquete."
            comment_on_merge_request(project_id, mr_iid, comment)
            unstable("[WARN]: ⚠️ MR !${mr_iid} sin change en el título: comentado, sin paquete de producción.")
            return
        }

        // 2. Job uat del micro: <country>/<appcode>/<repo>/uat (misma estructura que GitLab)
        def parts = (env.gitlabTargetRepoHttpUrl ?: env.gitlabSourceRepoHttpUrl ?: '').replaceFirst(/\.git$/, '').tokenize('/')
        if (parts.size() < 2) {
            error("[ERROR]: ❌ No se pudo obtener appcode/repo de la URL del repo del webhook ('${env.gitlabTargetRepoHttpUrl}').")
        }
        def appcode    = parts[parts.size() - 2]
        def repository = parts[parts.size() - 1]
        def job_name   = "${config.country}/${appcode}/${repository}/uat"

        currentBuild.description = "MR ${appcode}/${repository}: uat → main (${change})"
        println("[INFO]: ✅ Lanzando ${job_name} en modo MR: CHANGE=${change}, MR !${mr_iid}, commit ${commit}")

        try {
            build(job: job_name, wait: false, propagate: false, parameters: [
                string(name: 'BRANCH',        value: 'uat'),
                string(name: 'CHANGE',        value: change),
                string(name: 'MR_IID',        value: mr_iid),
                string(name: 'MR_PROJECT_ID', value: project_id),
                string(name: 'MR_COMMIT',     value: commit)
            ])
        }
        catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
            throw e
        }
        catch (Exception e) {
            error("[ERROR]: ❌ No se pudo lanzar '${job_name}': ${e.message ?: e.toString()}")
        }
    }
}

// 'CHANGE324234 nuevo reporte' → 'change324234'; sin change al inicio → ''. @NonCPS: el Matcher no es serializable.
@NonCPS
String change_from_title(String title) {
    def matcher = (title =~ /(?i)^change[0-9]+/)
    return matcher.find() ? matcher.group(0).toLowerCase() : ''
}

// Comenta el MR con la API de GitLab. No hace fallar el build: si no puede, deja [WARN] + UNSTABLE.
void comment_on_merge_request(String project_id, String mr_iid, String comment) {
    def server        = String.valueOf(env.GITLAB_URL ?: '').trim().replaceFirst(/\/+$/, '')
    def credential_id = String.valueOf(config.api_token_credential ?: 'gitlab-api-close-merge-request').trim()

    if (!server || !project_id || !mr_iid) {
        unstable("[WARN]: ⚠️ No se pudo comentar el MR: falta GITLAB_URL (propiedad de carpeta) o los datos del MR (proyecto '${project_id}', MR '${mr_iid}').")
        return
    }

    def code = ''
    withCredentials([string(credentialsId: credential_id, variable: 'GITLAB_API_TOKEN')]) {
        withEnv(["MR_NOTES_API=${server}/api/v4/projects/${project_id}/merge_requests/${mr_iid}/notes", "MR_COMMENT=${comment}"]) {
            // Token como variable del SHELL: no se interpola en Groovy ni queda en el log
            code = sh(script: '''#!/bin/sh
curl -sS -o /dev/null -w "%{http_code}" -X POST -H "PRIVATE-TOKEN: $GITLAB_API_TOKEN" \\
     --data-urlencode "body=$MR_COMMENT" "$MR_NOTES_API" || true''', returnStdout: true).trim()
        }
    }

    if (code in ['200', '201']) {
        println("[INFO]: ✅ Comentario agregado en el MR !${mr_iid}")
    } else {
        unstable("[WARN]: ⚠️ No se pudo comentar el MR !${mr_iid} (HTTP ${code ?: 'sin respuesta'}). Credencial: '${credential_id}'.")
    }
}
