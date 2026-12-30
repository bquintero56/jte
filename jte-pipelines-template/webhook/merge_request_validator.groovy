// Validador de Merge Requests de GitLab (job aparte del orquestador de pushes).
// Se dispara con cada MR abierto o actualizado de cualquier repo del grupo y valida la promoción de ramas:
//   rama de trabajo → dev → qa → uat → main (sin excepciones). Si el MR NO es válido lo COMENTA y lo CIERRA (API de GitLab).
//   MR válido uat → main: lanza el job uat del micro en modo MR (paquete de producción en Nexus; título change<números>).
//   No usa estados de commit (no bloquean: se pisan con el pipeline de la rama).
// URL del webhook en GitLab (solo "Merge request events"): la que muestra el trigger de este job → https://<jenkins>/project/<ruta-del-job>

timeout(time: execution.time, unit: execution.units) {

    node(jenkins_agent_label) {
        withFolderProperties {
            try {
                stage('Webhook: registrar trigger GitLab') {
                    // Credencial "Username with password": el password es el Secret token del webhook; el usuario no se usa
                    withCredentials([usernamePassword(credentialsId   : webhook_token_credential,
                                                      usernameVariable: 'GITLAB_WEBHOOK_USER',
                                                      passwordVariable: 'GITLAB_WEBHOOK_TOKEN')]) {
                        properties([
                            pipelineTriggers([
                                gitlab(
                                    triggerOnPush                 : false,     // los pushes los maneja push_orchestrator
                                    triggerOnMergeRequest         : true,      // MR abierto o actualizado
                                    triggerOnAcceptedMergeRequest : false,
                                    triggerOnClosedMergeRequest   : false,
                                    triggerOpenMergeRequestOnPush : 'never',
                                    triggerOnNoteRequest          : false,
                                    ciSkip                        : false,
                                    setBuildDescription           : false,
                                    branchFilterType              : 'All',
                                    secretToken                   : env.GITLAB_WEBHOOK_TOKEN
                                )
                            ])
                        ])
                    }
                }

                if (env.gitlabActionType != 'MERGE') {
                    println('[WARN]: ⚠️ Sin datos de Merge Request (ejecución manual o primera ejecución para registrar el trigger): no se valida nada.')
                } else {
                    def partes = (env.gitlabTargetRepoHttpUrl ?: env.gitlabSourceRepoHttpUrl ?: '').replaceFirst(/\.git$/, '').tokenize('/')
                    def repo   = partes.size() >= 2 ? "${partes[partes.size() - 2]}/${partes[partes.size() - 1]}" : '?'
                    currentBuild.description = "MR ${repo}: ${env.gitlabSourceBranch} → ${env.gitlabTargetBranch}"
                    validate_merge_request(env.gitlabSourceBranch, env.gitlabTargetBranch)

                    // MR válido uat → main: paquete de producción (título change<números>) con el job uat del micro
                    if (env.gitlabSourceBranch == 'uat' && env.gitlabTargetBranch == 'main') {
                        trigger_production_package()
                    }
                }
            }
            catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
                throw e     // conserva el estado ABORTED
            }
            catch (Exception e) {
                error("${e.message ?: e.toString()}")
            }
            finally {
                clean_job_workspace()
            }
        }
    }
}
