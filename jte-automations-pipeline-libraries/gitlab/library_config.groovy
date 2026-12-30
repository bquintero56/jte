// La librería gitlab:
//   GITLAB_URL, GITLAB_CREDENTIALS_ID (propiedades de la carpeta 'mexico') → checkout_code (la ruta del repo sale del nombre del job)
//   gitlab_stage / update_gitlab_status usan la conexión GitLab que el template declara en properties([... gitLabConnection(...)])
//   comment_merge_request usa GITLAB_URL y un token de GitLab (Secret text, scope api)
// En la config puede ir vacío: gitlab { }
fields {
    optional {
        api_token_credential = String     // comment_merge_request: credencial Secret text con token de GitLab (default 'gitlab-api-close-merge-request')
    }
}
