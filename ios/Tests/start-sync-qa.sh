#!/bin/sh
# Run in a terminal with JDK 21 and a booted, dedicated iOS simulator.
# Ctrl-C shuts down the isolated server and releases its in-memory H2 database.
set -eu
umask 077
if [ "$#" -ne 1 ]; then
    echo 'Usage: sh ios/Tests/start-sync-qa.sh <dedicated simulator UUID>' >&2
    exit 2
fi
simulator=$1
backend=$(CDPATH= cd -- "$(dirname -- "$0")/../../backend" && pwd)
run=$(mktemp -d "${TMPDIR:-/tmp}/lifediary-sync-qa.XXXXXXXX")
echo "QA_RUN_DIRECTORY=$run"
cp -R "$backend/src" "$backend/pom.xml" "$backend/mvnw" "$backend/.mvn" "$run/"
cd "$run"
export JAVA_HOME
JAVA_HOME=$(/usr/libexec/java_home -v 21)
export MAVEN_USER_HOME="$run/maven"
sh mvnw -B "-Dmaven.repo.local=$run/m2" test-compile dependency:build-classpath \
    -Dmdep.includeScope=test -Dmdep.outputFile=classpath.txt > build.log

# Only the per-run CA is installed in the named simulator. The signing key is discarded.
cat > ca.cnf <<'EOF'
[req]
distinguished_name=dn
prompt=no
x509_extensions=ca
[dn]
CN=Life Diary simulator QA
[ca]
basicConstraints=critical,CA:TRUE,pathlen:0
keyUsage=critical,keyCertSign,cRLSign
subjectKeyIdentifier=hash
EOF
cat > leaf.cnf <<'EOF'
[server]
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=DNS:localhost,IP:127.0.0.1
authorityKeyIdentifier=keyid
EOF
store_pass=$(openssl rand -hex 32)
export QA_STORE_PASSWORD="$store_pass"
{
    echo "storePassword=$store_pass"
    echo "controlKey=$(openssl rand -hex 32)"
    echo "instance=$(uuidgen)"
    echo 'port=0'
    echo 'webOrigin=https://localhost:5173'
} > control.properties
openssl req -new -x509 -newkey rsa:2048 -nodes -sha256 -days 2 -config ca.cnf -keyout ca.key -out ca.pem
openssl req -new -newkey rsa:2048 -nodes -subj '/CN=localhost' -keyout leaf.key -out leaf.csr
openssl x509 -req -sha256 -days 1 -in leaf.csr -CA ca.pem -CAkey ca.key -CAcreateserial \
    -extfile leaf.cnf -extensions server -out leaf.pem
openssl pkcs12 -export -inkey leaf.key -in leaf.pem -certfile ca.pem -name qa -out tls.p12 -passout env:QA_STORE_PASSWORD
rm ca.key leaf.key
unset QA_STORE_PASSWORD store_pass
openssl x509 -in ca.pem -outform DER -out tls.cer
xcrun simctl keychain "$simulator" add-root-cert "$run/tls.cer"

# Keep connections alive across long UI runs, including offline intervals.
exec "$JAVA_HOME/bin/java" -Xmx320m -Dspring.datasource.hikari.maximum-pool-size=3 \
    -Dspring.datasource.hikari.minimum-idle=3 -Dspring.datasource.hikari.max-lifetime=0 \
    -cp "target/test-classes:target/classes:$(cat classpath.txt)" \
    com.lifediary.auth.IsolatedDomainServer "$run"
