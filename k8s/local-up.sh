#!/usr/bin/env bash
# Build and deploy to the local kind cluster. Never touches other contexts.
set -euo pipefail
cd "$(dirname "$0")/.."

cluster=portfolio
kube=(kubectl --context "kind-$cluster")

if ! kind get clusters 2>/dev/null | grep -qx "$cluster"; then
  kind create cluster --name "$cluster" --wait 120s
fi

DOCKER_BUILDKIT=1 docker build --target app -t shelflife:local .
kind load docker-image shelflife:local --name "$cluster"

"${kube[@]}" apply -f k8s/namespace.yaml
# The database password is generated in the cluster and never stored in the repository.
if [[ -z "$("${kube[@]}" -n shelflife get secret shelflife-db --ignore-not-found -o name)" ]]; then
  "${kube[@]}" -n shelflife create secret generic shelflife-db \
    --from-literal=POSTGRES_DB=shelflife \
    --from-literal=POSTGRES_USER=shelflife \
    --from-literal=POSTGRES_PASSWORD="$(openssl rand -hex 24)"
fi

"${kube[@]}" apply -k k8s
"${kube[@]}" -n shelflife rollout status statefulset/postgres --timeout=180s
# The tag does not change between builds, so restart to pick up the new image.
"${kube[@]}" -n shelflife rollout restart deployment/shelflife
"${kube[@]}" -n shelflife rollout status deployment/shelflife --timeout=180s

echo "Open it with:"
echo "  kubectl --context kind-$cluster -n shelflife port-forward service/shelflife 8084:80"
