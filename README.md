# Nomad Deploy Plugin for Jenkins

Deploys [HashiCorp Nomad](https://developer.hashicorp.com/nomad) jobs from a Pipeline and watches the rollout:

- **Plan diff** before every deploy, in the log and on the build page
- **Rollout monitoring** until Nomad reports the deployment healthy, also across a Jenkins restart
- **The reason for a failure**: task events, the end of stderr, and why Nomad could not place a group
- **Canaries**: test them in the pipeline, then promote or roll back
- **Batch jobs**: wait until a migration is done

It uses the Nomad HTTP API. No `nomad` binary is needed on the agent.
(The [Nomad plugin](https://plugins.jenkins.io/nomad/) is something else: it runs Jenkins agents on Nomad.)

![Build page](docs/build.png)

More screenshots: [details of all deployments](docs/nomad.png), [a failed deploy in the Pipeline Graph View](docs/graph.png)

## Setup

1. Create a *Secret text* credential with a Nomad ACL token (not needed without ACLs). The token needs the namespace
   capabilities `submit-job`, `read-job` and, to show the output of failed tasks, `read-logs`.
2. Add the cluster in *Manage Jenkins » System » Nomad clusters*.

With Configuration as Code:

```yaml
unclassified:
  nomadDeploy:
    clusters:
      - name: "prod"
        address: "https://nomad.example.com:4646"
        credentialsId: "nomad-prod"
        namespace: "web"       # optional
        region: "eu"           # optional
        caCertificate: "..."   # optional, PEM
```

The agent that runs the step connects to Nomad, not the controller. The credentials are looked up in the context of
the job, so a token stored in a folder limits the cluster to jobs in that folder.

## Usage

```groovy
pipeline {
  agent any
  stages {
    stage('Deploy') {
      steps {
        nomadDeploy jobFile: 'deploy/shop.nomad.hcl', cluster: 'prod', vars: [image: "shop:${env.GIT_COMMIT}", count: 3]
      }
    }
  }
}
```

### Test a canary, then promote it

For a job with `canary` in its `update` block, `nomadDeploy` ends with the status `awaiting_promotion` as soon as the
canaries are healthy:

```groovy
def deployment = nomadDeploy jobFile: 'shop.nomad.hcl', cluster: 'prod', vars: [image: image]
try {
  sh './smoke-test.sh'
} catch (e) {
  nomadRollback jobId: deployment.jobId, cluster: 'prod'
  throw e
}
nomadPromote deploymentId: deployment.deploymentId, cluster: 'prod'
```

### Steps

| Step | |
|---|---|
| `nomadPlan` | Shows what a deploy would change |
| `nomadDeploy` | Plans, registers and waits for the rollout |
| `nomadPromote` | Promotes canaries and waits for the rest |
| `nomadRollback` | Reverts a job to `version`, by default the newest stable one before the current |

| Parameter | Steps | |
|---|---|---|
| `jobFile` | plan, deploy | HCL2 or JSON job file in the workspace |
| `vars` | plan, deploy | Values for `variable` blocks: strings, numbers, booleans, lists, maps |
| `varFiles` | plan, deploy | HCL variable files |
| `secretVars` | plan, deploy | `[variable: 'credentials-id']`, secret text |
| `cluster` | all | Name of a configured cluster; not needed if there is only one |
| `address`, `credentialsId` | all | Instead of `cluster` |
| `namespace` | all | Default: the one in the job file, else that of the cluster |
| `timeoutMinutes` | all | Default 30 |
| `promote` | deploy | Promote healthy canaries at once |
| `waitForCompletion` | deploy | Batch jobs: wait until they are done |
| `detach` | deploy | Only register the job |

All steps return a map with `status` (`successful`, `planned`, `awaiting_promotion`), `jobId`, `namespace`, `version`,
`deploymentId`, `changed`, `changes`, `url` and `durationMillis`. A failed rollout fails the step.

## Good to know

- Nomad parses the job file on the server, so HCL functions that read files, such as `file()`, do not work.
- The job is only registered if nobody changed it since the plan.
- **Secrets in the plan:** values of `secretVars` and fields with names such as `Env[DB_PASSWORD]` are hidden. Other
  values that are already part of the job are shown to everyone who can see the build. Better keep secrets out of the
  job, with Nomad Variables or Vault.
- Aborting the build does not stop the rollout in Nomad.
- Client certificates (mTLS) are not supported yet.
- Tested with Nomad 1.6.5 and 2.1.1.

## Development

`mvn verify` builds and tests the plugin, `mvn hpi:run` starts a Jenkins with it. Needs JDK 21 and Maven 3.9.6 or newer.

## License

[MIT](LICENSE)
