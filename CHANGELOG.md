# Changelog

## v0.6

- **New:** the page of a job or branch shows what is live on its clusters: version, build, newer commits and status
- Can be turned off under *Manage Jenkins » Nomad clusters*
- The controller has to reach Nomad for this; a job appears after its next `nomadDeploy`

## v0.5

- README explains the return value of the steps
- **Fixed:** status and icon stay on one line

## v0.4

- **Fixed:** a rollout is watched correctly after Jenkins restarts in the middle of it

## v0.3

- **New:** page *Nomad clusters* with status and load
- **New:** variables per cluster, for every deployment
- **New:** `nomadDeploy` returns the addresses of the canaries, to test them before the promotion
- Optional link in the menu bar

## v0.2

- The Nomad token is kept as a Jenkins secret in memory too

## v0.1

- First release: `nomadPlan`, `nomadDeploy`, `nomadPromote`, `nomadRollback`
- Watches the rollout and shows why it failed
