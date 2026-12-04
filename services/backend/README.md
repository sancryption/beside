# Optional backend scaffold

Conventional Python `src/` package layout and optional FastAPI/Pydantic dependency declarations. No ASGI application, routes, model calls, payload transport, persistence or telemetry collection exist. Do not claim `/v1/semantic-observation` works. No provider is selected. Optional dependencies are not installed by foundation checks.

Future adapters are provider-neutral and advisory. The gateway cannot own authoritative local state, verification, consent or safety. Resolve authentication, actual frame transport, clock domains/TTL, supersession and provider data practices in ARC-001 before implementing it.

Python 3.11+ is the baseline. Future authorized local installation: `python -m pip install -e "services/backend[gateway]"`; do not run this merely to check the present namespace scaffold.
