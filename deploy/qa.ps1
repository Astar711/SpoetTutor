# Dot source from the repository root. Isolated from the development stack.
. "$PSScriptRoot/local.ps1"
# The versioned load driver writes to this local scratch directory.
$null=New-Item -ItemType Directory -Path "$PSScriptRoot/../验证记录" -Force
$env:ST_REDIS_PORT='26379'
$env:ST_MQ_PORT='25673'
$env:ST_DB_PORT='13306'
$env:SERVER_PORT='18080'
$env:SPORT_CLOSURE_SECONDS='5' # short cooling-off solely in isolated local QA
$env:SPRING_DATA_REDIS_PORT=$env:ST_REDIS_PORT
$env:SPRING_RABBITMQ_PORT=$env:ST_MQ_PORT
$env:SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:13306/sporttutor?sslMode=REQUIRED&connectionTimeZone=Asia/Shanghai'
$env:SPRING_FLYWAY_URL=$env:SPRING_DATASOURCE_URL
$env:COMPOSE_PROJECT_NAME='sporttutor-qa'
docker compose -f "$PSScriptRoot/compose.yaml" up -d --wait
if ($LASTEXITCODE) {throw 'QA services not ready'}
