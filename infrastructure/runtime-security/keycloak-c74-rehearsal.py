"""Exercise the two published issuers and rollback with synthetic data on isolated C72 PostgreSQL."""
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
import uuid

BASE = Path(__file__).resolve().parent
PROOF = BASE / "proofs/c74-keycloak"
OLD = "ghcr.io/claidd/otziv-security@sha256:df30b76360ce8b273f7076a7ff3f545895daf01a57be017ee4e4fdddd1182fe7"
PG = "ghcr.io/claidd/otziv-security@sha256:7389cb21c2e0ebd6b92850c1897401962838904641bd6f16ccf1bd565820a1c7"
NODE = "ghcr.io/claidd/otziv-security@sha256:9960bbfc6f57a03ced4808c0cd265654e4fd43bc47485864a6c4bc1de6bd4862"
OWNER = "otziv-kc74-" + uuid.uuid4().hex[:12]
LABEL = "com.otziv.kc74.owner"
NETWORK = OWNER + "-internal"
CONTAINERS = []
CHECKS = []
BRIDGE = """let s = '';
for await(const part of process.stdin) s += part;
const {base, password} = JSON.parse(s);
const check = (ok, what) => { if(!ok) throw Error(what); };
const read = (path, opts={}) => fetch(base+path,{redirect:'manual',signal:AbortSignal.timeout(10000),...opts});
try {
  const ready = await fetch(base.replace(':8080',':9000')+'/health/ready',{signal:AbortSignal.timeout(5000)});
  if (ready.status!==200 || (await ready.json()).status!=='UP') process.exit(15);
} catch { process.exit(15); }
const realm='/realms/master';
const info=await read(realm+'/.well-known/openid-configuration');
check(info.ok && (await info.json()).issuer===base+realm,'discovery');
const exchange = async fields=>{
  const r=await read(realm+'/protocol/openid-connect/token',{method:'POST',
      body:new URLSearchParams({client_id:'admin-cli',...fields})});
  check(r.status===200,'login');
  const data=await r.json();
  check(data.access_token && data.refresh_token,'tokens');
  return data;
};
const first = await exchange({grant_type:'password',username:'rehearsal',password});
const refreshed = await exchange({grant_type:'refresh_token',refresh_token:first.refresh_token});
const user=await read('/admin/realms/master/users?username=rehearsal&exact=true',
   {headers:{Authorization:'Bearer '+refreshed.access_token}});
check(user.status===200 && (await user.json()).length===1,'admin read');
const denied=await read(realm+'/otziv-security/generation/00000000-0000-0000-0000-000000000000');
check(denied.status===401,'provider must reject anonymous access');
console.log('PASS');
"""


def docker(*args, data=None, env=None, timeout=120, required=True):
    proc = subprocess.run(["docker", *args], input=data, capture_output=True,
                          timeout=timeout, env={**os.environ, **(env or {})})
    if required and proc.returncode:
        raise RuntimeError("docker " + args[0] + " failed (" + str(proc.returncode) + ")")
    return proc


def inspect(kind, name):
    return json.loads(docker(kind, "inspect", name).stdout)[0]


def check(key, value):
    if not value:
        raise RuntimeError(key)
    CHECKS.append(key)
    print(key, flush=True)


def start(name, ref, options=(), args=(), env=None):
    name = OWNER + "-" + name
    extra = [item for key in (env or {}) for item in ("-e", key)]
    docker("run", "-d", "--pull=never", "--name", name, "--network", NETWORK,
           "--label", LABEL + "=" + OWNER, "--security-opt", "no-new-privileges:true",
           *options, *extra, ref, *args, env=env)
    CONTAINERS.append(name)
    obj = inspect("container", name)
    if (obj["Config"]["Image"] != ref or obj["HostConfig"]["PortBindings"]
            or obj["HostConfig"]["Binds"] or obj["HostConfig"]["NetworkMode"] != NETWORK):
        raise RuntimeError("unexpected container configuration")
    return name


def postgres(name, password):
    db = start(name, PG, env={"POSTGRES_USER": "rehearsal", "POSTGRES_DB": "rehearsal",
                              "POSTGRES_PASSWORD": password})
    for _ in range(90):
        if not docker("exec", db, "pg_isready", "-h", "127.0.0.1", "-U", "rehearsal",
                      required=False).returncode:
            return db
        time.sleep(1)
    raise RuntimeError("database readiness")


def sql(db, query):
    return docker("exec", db, "psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "rehearsal",
                  "-c", query).stdout


def login(stage, ref, db, runner, db_password, admin_password):
    cfg = {"KC_DB": "postgres", "KC_DB_URL": "jdbc:postgresql://" + db + ":5432/rehearsal",
           "KC_DB_USERNAME": "rehearsal", "KC_DB_PASSWORD": db_password,
           "KC_HEALTH_ENABLED": "true", "KC_HTTP_ENABLED": "true", "KC_HOSTNAME_STRICT": "false",
           "JAVA_OPTS_KC_HEAP": "-Xms192m -Xmx768m"}
    if stage == "baseline":
        cfg.update(KC_BOOTSTRAP_ADMIN_USERNAME="rehearsal", KC_BOOTSTRAP_ADMIN_PASSWORD=admin_password)
    host = start(stage, ref, ("--memory", "1536m"), ("start", "--optimized"), cfg)
    payload = json.dumps({"base": "http://" + host + ":8080", "password": admin_password}).encode()
    for _ in range(110):
        if not inspect("container", host)["State"]["Running"]:
            raise RuntimeError("issuer exited " + stage)
        probe = docker("exec", "-i", runner, "node", "--input-type=module", "-e", BRIDGE,
                       data=payload, required=False)
        if probe.returncode != 15:
            break
        time.sleep(2)
    check(stage + "_health_discovery_login_refresh_admin_provider",
          not probe.returncode and probe.stdout.strip() == b"PASS")
    docker("stop", "--time=40", host)


def snapshot(db):
    parts = [sql(db, "SELECT table_name,column_name,data_type,is_nullable FROM information_schema.columns "
                     "WHERE table_schema='public' ORDER BY table_name,ordinal_position")]
    for table in ("credential", "user_role_mapping", "keycloak_role"):
        parts.append(sql(db, "SELECT row_to_json(r) FROM " + table + " r ORDER BY row_to_json(r)::text"))
    if not all(parts):
        raise RuntimeError("missing schema, credentials or roles")
    return [hashlib.sha256(x).digest() for x in parts]


def main():
    pub = json.loads((PROOF / "publication/publication.json").read_bytes())
    new = pub["reference"]
    if (pub["result"] != "PASS" or pub["manifestSet"] != "c74-keycloak" or new == OLD
            or not re.fullmatch(r"ghcr\.io/claidd/otziv-security@sha256:[a-f0-9]{64}", new)):
        raise RuntimeError("published candidate required")
    check("local_engine", not os.environ.get("DOCKER_HOST") and
          docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}").stdout.startswith((b"npipe://", b"unix://")))
    for ref in (OLD, new, PG, NODE):
        image = inspect("image", ref)
        if ref not in image["RepoDigests"] or image["Architecture"] != "amd64":
            raise RuntimeError("unexpected image")
    password, auth = secrets.token_urlsafe(32), secrets.token_urlsafe(30)
    docker("network", "create", "--internal", "--label", LABEL + "=" + OWNER, NETWORK)
    try:
        check("isolated_network", inspect("network", NETWORK)["Internal"])
        client = start("client", NODE, ("--read-only", "--cap-drop=ALL", "--entrypoint=node"),
                       ("-e", "setInterval(()=>{},100000)"))
        pg = postgres("db", password)
        login("baseline", OLD, pg, client, password, auth)
        sql(pg, "CREATE TABLE c74_probe(k int PRIMARY KEY, v text)")
        previous = snapshot(pg)
        login("candidate", new, pg, client, password, auth)
        check("unchanged_schema_credentials_roles", previous == snapshot(pg))
        sql(pg, "INSERT INTO c74_probe VALUES (74, 'persisted')")
        dump = docker("exec", pg, "pg_dump", "-Fc", "-U", "rehearsal", "rehearsal").stdout
        check("snapshot", dump.startswith(b"PGDMP"))
        login("rollback", OLD, pg, client, password, auth)
        check("rollback_data", previous == snapshot(pg) and sql(pg, "SELECT v FROM c74_probe").strip() == b"persisted")
        fresh = postgres("restore", password)
        docker("exec", "-i", fresh, "pg_restore", "--exit-on-error", "-U", "rehearsal",
               "-d", "rehearsal", data=dump)
        login("restored", OLD, fresh, client, password, auth)
        check("restored_data", previous == snapshot(fresh) and sql(fresh, "SELECT v FROM c74_probe").strip() == b"persisted")
    finally:
        for name in reversed(CONTAINERS):
            if inspect("container", name)["Config"]["Labels"].get(LABEL) == OWNER:
                docker("rm", "--force", "--volumes", name)
        if inspect("network", NETWORK)["Labels"].get(LABEL) == OWNER:
            docker("network", "rm", NETWORK)
    result = {"schema": "otziv-keycloak-c74-rehearsal-v1", "result": "PASS", "checks": CHECKS,
              "sourceSha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
              "parent": OLD, "candidate": new, "postgres": PG, "client": NODE, "data": "synthetic"}
    (PROOF / "rehearsal.json").write_bytes((json.dumps(result, indent=2) + "\n").encode())


if __name__ == "__main__":
    main()
