#!/usr/bin/env bash
# Mint (or revoke) a short debug Webapp session for the local gateway, for CDP-driven checks on the
# emulator. Writes $SCRATCH/debug-session.json (0600). Usage: debug-session.sh mint|revoke
set -euo pipefail
SCRATCH=${SCRATCH:-/root/.hermes/cache/scratch}
F=$SCRATCH/debug-session.json
GW_PID=$(pgrep -f 'hermes.*gateway run' | head -1)
SITE=$(grep -o "/[^ ]*site-packages" /proc/$GW_PID/maps | sort -u | head -1)
PY=${SITE%/lib/*}/bin/python
export HERMES_HOME=${HERMES_HOME:-/root/.hermes}
cd "$HERMES_HOME/hermes-agent"
umask 077
"$PY" - "$1" "$F" <<'EOF' 2>&1 | grep -v WARNING
import sys, json, os, hashlib
sys.path.insert(0, os.getcwd())
from plugins.dashboard_auth.basic import BasicAuthProvider, _settings
from hermes_cli import webapp_sign_in
mode, path = sys.argv[1], sys.argv[2]
p = BasicAuthProvider(**_settings())
home = os.environ['HERMES_HOME']
if mode == 'mint':
    s = p._mint_session(_settings()['username'])
    tok = open(os.path.join(home, 'webapp', 'session-token')).read().strip()
    json.dump({'at': s.access_token, 'rt': s.refresh_token, 'gw': hashlib.sha256(home.encode()).hexdigest()[:16],
               'signin': webapp_sign_in.binding(tok)}, open(path, 'w'))
    print('minted')
else:
    d = json.load(open(path))
    p.revoke_session(refresh_token=d['rt']); p.revoke_access_session(access_token=d['at'])
    os.remove(path); print('revoked')
EOF
