// CI de componentes JBoss — job 'uat': rama uat. Tiene DOS modos según el parámetro CHANGE:
//
//   PUSH (CHANGE vacío; lo lanza el orquestador con cada push a uat) → despliega en UAT:
//     checkout → compile → unit test → checkstyle → build → carpeta temporal → copia → job de CD → borra la carpeta temporal
//
//   MERGE REQUEST (CHANGE = change<números>; lo lanza el validador con el MR uat → main) → paquete de PRODUCCIÓN en Nexus:
//     checkout → ¿ya existe el paquete del change en Nexus?
//       no → compile → unit test → checkstyle → build → sube a Nexus (<pais>/<appcode>/<micro>/prod/<change>/ + commit.txt)
//       sí → no compila ni sube. Si el MR recibió commits nuevos después de crear el paquete, lo COMENTA en el MR (no lo cierra).
//     No despliega en UAT (eso lo hace el push).
//
// Cada etapa (gitlab_stage) informa su estado en GitLab junto al commit (conexión GitLab en properties).
// Los parámetros se registran en la primera ejecución con este template: lanzarlo una vez a mano antes de que lo use el validador.
properties([
    buildDiscarder(logRotator(numToKeepStr: log_rotator)),
    disableConcurrentBuilds(),
    durabilityHint('PERFORMANCE_OPTIMIZED'),
    [
        $class                    : 'EnvInjectJobProperty',
        info                      : [
            loadFilesFromMaster: false,
            propertiesContent  : job_environments
        ],
        keepBuildVariables        : true,
        keepJenkinsSystemVariables: true,
        on                        : true
    ],
    gitLabConnection(gitLabConnection: 'api-gitlab_connection_java_repositorie'),   // conexión GitLab (System) para el estado por etapa
    parameters([
        string(name: 'BRANCH',        defaultValue: 'uat', description: 'Rama a compilar (la manda el orquestador o el validador de MR)'),
        string(name: 'CHANGE',        defaultValue: '',    description: 'Vacío = push (despliega en UAT). change<números> = MR uat → main (paquete de producción en Nexus)'),
        string(name: 'MR_IID',        defaultValue: '',    description: 'Modo MR: número del Merge Request (para comentarlo)'),
        string(name: 'MR_PROJECT_ID', defaultValue: '',    description: 'Modo MR: ID del proyecto de GitLab (para comentar el MR)'),
        string(name: 'MR_COMMIT',     defaultValue: '',    description: 'Modo MR: último commit del MR cuando llegó el evento (informativo)')
    ])
])

// Modo: CHANGE en minúsculas (CHANGE324234 → change324234)
def change             = String.valueOf(params.CHANGE ?: '').trim().toLowerCase()
def merge_request_mode = change ? true : false

// Parámetros para el job de CD (despliegue) y si se espera a que termine
def wait_job_execution = true
def jboss_pipeline_parameters = [
    string(name: 'COMPONENT_NAME',      value: component_name),
    string(name: 'COMPONENT_PACKAGING', value: component_packaging)
]

timeout(time: execution.time, unit: execution.units) {

    node(jenkins_agent_label) {
        withFolderProperties {
            try {
                if (merge_request_mode && !change.matches('change[0-9]+')) {
                    error("[ERROR]: ❌ CHANGE no válido: '${params.CHANGE}' (debe ser change + números, ej. change324234).")
                }
                currentBuild.description = merge_request_mode ? "MR ${change} (paquete de producción)" : 'Push (despliegue UAT)'
                println("[INFO]: Modo: ${merge_request_mode ? "MERGE REQUEST ${change} → paquete de producción en Nexus" : 'PUSH → despliegue en UAT'}")

                def source = [:]
                gitlab_stage('GitLab: checkout') {
                    source = checkout_code(uat.short_name)
                }

                // ---------------- Modo MERGE REQUEST: paquete de producción ----------------
                def build_package = true
                if (merge_request_mode) {
                    if (params.MR_COMMIT && source.commit && params.MR_COMMIT != source.commit) {
                        println("[WARN]: ⚠️ La rama uat avanzó desde el evento del MR (MR: ${params.MR_COMMIT}, uat ahora: ${source.commit}). Se usa el commit actual de uat, que es el que se va a mergear.")
                    }

                    gitlab_stage('Nexus: check package') {
                        def existing = check_production_package(change)
                        if (existing.exists) {
                            build_package = false
                            if (existing.commit && existing.commit != source.commit) {
                                def warning = "⚠️ **Paquete de producción desactualizado (${change})**\n\n" +
                                              "Este MR recibió commits nuevos después de generar el paquete en Nexus.\n\n" +
                                              "- Paquete en Nexus: commit `${existing.commit}`\n" +
                                              "- Rama uat ahora: commit `${source.commit}`\n\n" +
                                              "El paquete de producción **NO incluye** esos cambios. Para incluirlos, usa un change nuevo en el título del MR."
                                println("[WARN]: ⚠️ El paquete de ${change} se compiló con ${existing.commit} y uat ya está en ${source.commit}: se comenta el MR.")
                                comment_merge_request(params.MR_PROJECT_ID, params.MR_IID, warning)
                                unstable("[WARN]: ⚠️ Paquete de ${change} desactualizado respecto a uat (ver comentario en el MR !${params.MR_IID}).")
                            } else {
                                println("[INFO]: ✅ El paquete de ${change} ya está en Nexus con este commit: no se vuelve a compilar")
                            }
                        }
                    }
                }

                // ---------------- Compilación (push siempre; MR solo si no existe el paquete) ----------------
                if (build_package) {
                    gitlab_stage('Maven: compile code') {
                        compile_code()
                    }

                    gitlab_stage('Maven: unit test') {
                        run_unit_test()
                    }

                    gitlab_stage('Maven: checkstyle') {
                        check_code_styles()
                    }

                    gitlab_stage('Maven: build binary') {
                        build_component()
                    }
                }

                if (merge_request_mode) {
                    if (build_package) {
                        gitlab_stage('Nexus: publish package') {
                            publish_artifact_to_nexus(change, source.commit)
                        }
                    }
                }
                // ---------------- Modo PUSH: despliegue en UAT ----------------
                else {
                    gitlab_stage('JBoss: create temporary folder') {
                        create_temporary_folder()
                    }

                    gitlab_stage('JBoss: copy artifact') {
                        copy_artifact_on_server()
                    }

                    gitlab_stage('JBoss: trigger deploy job') {
                        trigger_jboss_deploy_job(uat.deployment_project, jboss_pipeline_parameters, wait_job_execution)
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
                // Modo push: siempre (éxito, fallo o abort) borra la carpeta temporal de los servidores. En modo MR no se creó.
                if (!merge_request_mode) {
                    stage('JBoss: remove temporary folder') {
                        remove_temporary_folder()
                    }
                }
                clean_job_workspace()
            }
        }
    }
}
