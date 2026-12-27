# Nomad Deploy Plugin for Jenkins

Deploys [HashiCorp Nomad](https://developer.hashicorp.com/nomad) jobs from a Pipeline and watches the rollout:

- **Plan diff** before every deploy, in the log and on the build page
- **Rollout monitoring** until Nomad reports the deployment healthy, also across a Jenkins restart
- **The reason for a failure**: task events, the end of stderr, and why Nomad could not place a group
- **Canaries**: test exactly them in the pipeline, then promote or roll back
- **Batch jobs**: wait until a migration is done
- **Cluster overview** in *Manage Jenkins*: status, load, and variables that every deployment gets

It uses the Nomad HTTP API. No `nomad` binary is needed on the agent.
(The [Nomad plugin](https://plugins.jenkins.io/nomad/) is something else: it runs Jenkins agents on Nomad.)

![Build page](docs/build.png)

More screenshots: [details of all deployments](docs/nomad.png), [a failed deploy in the Pipeline Graph View](docs/graph.png)

## Setup

1. Create a *Secret text* credential with a Nomad ACL token (not needed without ACLs). The token needs the namespace
   capabilities `submit-job`, `read-job` and, to show the output of failed tasks, `read-logs`.
2. Add the cluster in *Manage Jenkins » Nomad clusters » Configure*.

With Configuration as Code:

```yaml
unclassified:
  nomadDeploy:
    showInMenu: true           # optional, see "Cluster overview"
    clusters:
      - name: "prod"
        address: "https://nomad.example.com:4646"
        credentialsId: "nomad-prod"
        namespace: "web"       # optional
        region: "eu"           # optional
        caCertificate: "..."   # optional, PEM
        vars:                  # optional, for every deployment
          - name: "spring_profile"
            value: "prod"
```

The agent that runs the step connects to Nomad, not the controller. The credentials are looked up in the context of
the job, so a token stored in a folder limits the cluster to jobs in that folder.

### Cluster overview

*Manage Jenkins » Nomad clusters* shows for every cluster the version, the leader, the jobs and the load of the nodes:

![Nomad clusters](docs/clusters.png)

*Reserved* is what the running jobs asked for in `resources`. It decides whether Nomad can place another allocation.
*Used* is what the whole machine really needs at the moment.

*Configure » Show the status page in the Jenkins menu bar* adds a link to it. The page and the link are only visible to
administrators.

The controller reads this from Nomad, not an agent. With ACLs, the token also needs `node { policy = "read" }`, and the
credential has to be a global one. Without that the page says what it cannot show; deployments still work.

### What is live

The page of a job or branch shows above its builds what runs right now on the clusters it deploys to:

![Live on Nomad](docs/live.png)

- **Version** is the tag of the image, or the version in Nomad for jobs without images.
- **Build** is the one that deployed it, even if that was another branch. Rollbacks are recognized too, no matter if
  the pipeline, Nomad or somebody in the Nomad UI did it. *No known build* means that the version did not come from
  `nomadDeploy`.
- **Newer commits** are in later builds of this branch, but not live yet.
- **Status** has the running and the desired number of instances. It does not know about failing health checks in
  Consul.

The table is for information only and updates itself every 30 seconds. A Nomad job appears after its next `nomadDeploy`
to a configured cluster; steps with `address` do not count.

The controller asks Nomad, not an agent, with the global credential of the cluster. Everybody who may see the job sees
the table. To hide it everywhere, turn off *Manage Jenkins » Nomad clusters » Configure » Show on the page of a job what
runs on the clusters it deploys to* (`showOnJobPages: false` in JCasC).

### Variables for every deployment

Values that belong to an environment, such as a Spring profile, are set once at the cluster:

![Cluster configuration](docs/configure.png)

A job file only has to declare the variable:

```hcl
variable "spring_profile" { type = string }

job "shop" {
  # …
      env {
        SPRING_PROFILES_ACTIVE = var.spring_profile
      }
}
```

- Every `nomadDeploy` and `nomadPlan` on this cluster gets the variables. The log shows which ones were used.
- Job files that do not declare a variable just do not get it. JSON job files have no variables.
- `vars`, `varFiles` and `secretVars` of a step win over the cluster.
- The values are visible in the build log. Do not put secrets there.
- Several environments on one Nomad cluster: add it once per environment, each with its own name, namespace and
  variables.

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

A canary is an instance of the new version that runs next to the old one. The pipeline tests this one instance while
all users still get the old version. Only if the tests pass does Nomad replace the rest.

| | Old instances | Canary |
|---|---|---|
| `nomadDeploy` | keep running, get all requests | starts, gets no requests from the load balancer |
| Tests | keep running, get all requests | called directly by the pipeline |
| `nomadPromote` | are replaced step by step | becomes a normal instance |
| or `nomadRollback` | keep running | is stopped |

#### 1. The job file: keep the canary out of the load balancer

Nomad registers a canary in Consul with `canary_tags` instead of `tags`, and switches to `tags` on promotion.
[Fabio](https://fabiolb.net) only routes to services with a `urlprefix-` tag. So a canary without this tag gets no
requests from Fabio:

```hcl
job "shop" {
  update {
    canary       = 1       # one instance of the new version
    max_parallel = 1       # after the promotion, replace one at a time
    auto_promote = false   # the pipeline decides
  }

  group "web" {
    count = 2

    network {
      port "http" {}       # the plugin returns the address of this port
    }

    service {
      name        = "shop"
      port        = "http"
      tags        = ["urlprefix-shop.example.com/"]
      canary_tags = ["canary"]

      check {
        type     = "http"
        path     = "/actuator/health"
        interval = "10s"
        timeout  = "2s"
      }
    }
    # task …
  }
}
```

Nomad counts the canary as healthy when this check passes. Only then does `nomadDeploy` return.

To open the canary in a browser as well, give it its own host name in Fabio:
`canary_tags = ["urlprefix-canary.shop.example.com/"]`.

With other load balancers it works the same way if they select services by tag. For Traefik, for example, that means
other `traefik.` tags in `canary_tags`.

#### 2. The pipeline: test exactly the canary

`nomadDeploy` ends with the status `awaiting_promotion` as soon as the canaries are healthy, and returns their
addresses in `canaries`. Any test that takes an address works:

```groovy
def shop

pipeline {
  agent any
  stages {
    stage('Deploy canary') {
      steps {
        script {
          shop = nomadDeploy jobFile: 'shop.nomad.hcl', cluster: 'production', vars: [image: "shop:${env.GIT_COMMIT}"]
        }
      }
    }
    stage('Test canary') {
      when { expression { shop.status == 'awaiting_promotion' } }
      steps {
        sh "./smoke-test.sh http://${shop.canaries[0].ports.http}"
      }
      post {
        unsuccessful {
          nomadRollback jobId: shop.jobId, cluster: 'production'
        }
      }
    }
    stage('Promote') {
      when { expression { shop.status == 'awaiting_promotion' } }
      steps {
        nomadPromote deploymentId: shop.deploymentId, cluster: 'production'
      }
    }
  }
}
```

`canaries` is a list with one entry per healthy canary:

```groovy
[[allocation: '47c791c0-…', group: 'web', node: 'node-1', ports: [http: '10.0.0.5:21410']]]
```

`ports` has the labels of the `port` blocks in the `network` block of the group.

#### 3. What to watch out for

- **The first deployment has no canary.** Nomad has nothing to compare with, so the job starts directly, the status is
  `successful` and `canaries` is empty. That is why the example has the two `when` conditions.
- **Network:** the agent that runs the tests needs access to the dynamic ports of the Nomad nodes (by default 20000 to
  32000).
- **Only the load balancer is kept away.** The canary is registered under the same service name. Other services that
  look up `shop` in Consul without a tag, for example as `shop.service.consul`, can reach it.
- **The canary is a real instance.** It uses the real database, reads from queues and runs scheduled tasks. Database
  changes have to work with the old and the new version at the same time.
- **Keep `onFailure: 'failure'`** (the default) for the tests. An unstable build would go on to the promotion.
- **Aborting the build** during the tests also rolls back. If Jenkins fails at this point, the canary waits; promote or
  revert it in the Nomad UI.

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

### Return value

```groovy
def shop = nomadDeploy jobFile: 'shop.nomad.hcl', cluster: 'production'
echo "${shop.jobId} version ${shop.version}: ${shop.status}, ${shop.url}"
```

All four steps return the same map:

| Key | Type | | Example |
|---|---|---|---|
| `status` | String | `successful`, `awaiting_promotion` (only `nomadDeploy`) or `planned` (only `nomadPlan`) | `successful` |
| `jobId` | String | ID of the job | `shop` |
| `namespace` | String | Namespace of the job | `default` |
| `version` | Number | Version of the job in Nomad; `-1` after `nomadPlan` | `12` |
| `deploymentId` | String | ID of the deployment, for `nomadPromote`. Empty if there is none: `nomadPlan`, `detach`, batch and system jobs | `5f0c2a7e-…` |
| `changed` | Boolean | Whether the plan found a difference; always `true` after `nomadPromote` and `nomadRollback` | `true` |
| `changes` | Number | Changed fields in the plan; `0` for a new job, `nomadPromote` and `nomadRollback` | `3` |
| `canaries` | List | The healthy canaries if `status` is `awaiting_promotion`, else empty | see below |
| `url` | String | Link to the job in the Nomad UI | `https://nomad.example.com/ui/jobs/…` |
| `durationMillis` | Number | Duration of the step | `48211` |

Each entry of `canaries` is a map:

| Key | Type | | Example |
|---|---|---|---|
| `allocation` | String | ID of the allocation | `47c791c0-…` |
| `group` | String | Task group | `web` |
| `node` | String | Name of the Nomad client | `node-1` |
| `ports` | Map | Label of the port to its address | `[http: '10.0.0.5:21410']` |

With `detach`, `successful` only means that the job is registered. A failed rollout fails the step, which then returns
nothing.

## Works well with

Optional, this plugin needs none of them:

- [Apidog](https://github.com/Borsty/jenkins-apidog) tests a canary, if the requests use `{{baseUrl}}` as their base URL:
  `apidogRun suite: '981', project: '373200', environment: '521846', envVars: [baseUrl: "http://${shop.canaries[0].ports.http}"]`
- [Docker Build](https://github.com/Borsty/jenkins-docker-build) returns the image with its digest, so that Nomad runs exactly this one:
  `vars: [image: dockerBuild('shop/checkout').ref]`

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
