#!/bin/bash
# Build both images, push them, and restart the server on the new version. Run after "terraform apply".
set -euo pipefail
export AWS_PAGER=""
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
out() { terraform -chdir="$HERE" output -raw "$1"; }

REGION="$(out region)"
SERVER="$(out server_id)"
TAG="$(git -C "$ROOT" rev-parse --short HEAD)-$(date +%Y%m%d%H%M%S)"
API_IMAGE="$(out api_repository):$TAG"
ADMIN_IMAGE="$(out admin_repository):$TAG"

aws ecr get-login-password --region "$REGION" |
	docker login --username AWS --password-stdin "${API_IMAGE%%/*}"
docker build --platform linux/arm64 -t "$API_IMAGE" "$ROOT/backend"
docker build --platform linux/arm64 -t "$ADMIN_IMAGE" "$ROOT/admin-web"
docker push "$API_IMAGE"
docker push "$ADMIN_IMAGE"

# Files and script travel in one SSM command, so no SSH port or key is needed. No secrets are in it.
b64() { base64 <"$1" | tr -d '\n'; }
PARAMS="$(python3 -c '
import json, sys
region, api, admin, compose, caddy, script = sys.argv[1:]
print(json.dumps({"commands": [
    "set -e",
    "mkdir -p /opt/property",
    f"echo {compose} | base64 -d > /opt/property/compose.server.yaml",
    f"echo {caddy} | base64 -d > /opt/property/Caddyfile",
    f"echo {script} | base64 -d > /opt/property/remote-deploy.sh",
    f"REGION={region} API_IMAGE={api} ADMIN_IMAGE={admin} bash /opt/property/remote-deploy.sh",
], "executionTimeout": ["900"]}))
' "$REGION" "$API_IMAGE" "$ADMIN_IMAGE" "$(b64 "$HERE/compose.server.yaml")" "$(b64 "$HERE/Caddyfile")" "$(b64 "$HERE/remote-deploy.sh")")"

ID="$(aws ssm send-command --region "$REGION" --instance-ids "$SERVER" --document-name AWS-RunShellScript \
	--parameters "$PARAMS" --query Command.CommandId --output text)"
echo "Deploying $TAG (command $ID)..."
while :; do
	sleep 10
	STATUS="$(aws ssm get-command-invocation --region "$REGION" --command-id "$ID" --instance-id "$SERVER" \
		--query Status --output text 2>/dev/null || echo Pending)"
	case "$STATUS" in Pending | InProgress | Delayed) ;; *) break ;; esac
done
aws ssm get-command-invocation --region "$REGION" --command-id "$ID" --instance-id "$SERVER" \
	--query '[StandardOutputContent,StandardErrorContent]' --output text
echo "Result: $STATUS"
[ "$STATUS" = Success ]
