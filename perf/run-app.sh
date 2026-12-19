#!/bin/sh
set -eu

cd "$(dirname "$0")/.."
java_home=$(/usr/libexec/java_home -F -v 21)

if [ ! -f build/libs/app.jar ]; then
    echo "먼저 ./gradlew bootJar --no-daemon을 실행하세요." >&2
    exit 1
fi

# 현재 디렉터리의 .env, 외부 Spring 설정 및 사용자 AWS 설정을 사용하지 않는다.
exec /usr/bin/env -i PATH=/usr/bin:/bin \
    AWS_EC2_METADATA_DISABLED=true AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null \
    AWS_ENDPOINT_URL_S3=http://127.0.0.1:1 \
    /usr/bin/sandbox-exec -f perf/jvm.sb \
    "$java_home/bin/java" -Xmx512m -Duser.timezone=Asia/Seoul \
    -jar build/libs/app.jar --spring.config.location=classpath:/ \
    --spring.profiles.active=perf
