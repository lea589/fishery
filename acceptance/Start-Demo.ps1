#requires -Version 7.2
# Run in a new process via pwsh -File. Only the new, randomly named database is initialized.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
foreach ($tool in 'node','mysql','mvn','java','Start-ThreadJob') { Get-Command $tool | Out-Null }
if (!( $env:FISH_DB_PASSWORD )) { throw '请先配置 FISH_DB_PASSWORD' }
if (Get-NetTCPConnection -LocalPort 18080 -State Listen -ErrorAction SilentlyContinue) {
    throw '请先停止占用 18080 的后端，避免与开发库混用。'
}
if (!$env:FISH_ACCEPT_PASSWORD) { $env:FISH_ACCEPT_PASSWORD = Read-Host '本次演练账号的临时密码' -MaskInput }
if ($env:FISH_ACCEPT_PASSWORD.Length -lt 10 -or [Text.Encoding]::UTF8.GetByteCount($env:FISH_ACCEPT_PASSWORD) -gt 72) {
    throw '临时密码至少 10 个字符，最多 72 字节。'
}
$repo = Join-Path $HOME '.m2/repository/org/springframework'
$jars = foreach ($part in 'security/spring-security-crypto','spring-jcl') {
    $artifact = Split-Path $part -Leaf
    $jar = Get-ChildItem "$repo/$part/6.*/$artifact-*.jar" |
        Where-Object Name -Match '-6\.\d+\.\d+\.jar$' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (!$jar) { throw '请先在 server 执行 mvn test 下载依赖' }
    $jar.FullName
}
$hash = java --class-path ($jars -join ';') "$PSScriptRoot/DemoHash.java"
if ($LASTEXITCODE -or $hash -notmatch '^\$2[aby]\$\d\d\$[./A-Za-z0-9]{53}$') { throw '未生成临时账号密码摘要' }
$db = 'fishery_demo_' + [guid]::NewGuid().ToString('N').Substring(0,12)
$user = $env:FISH_DB_USER ?? 'root'
$env:MYSQL_PWD = $env:FISH_DB_PASSWORD
$mysqlArgs = @('--host=127.0.0.1','--port=3306',"--user=$user",'--default-character-set=utf8mb4')
mysql @mysqlArgs -e "CREATE DATABASE $db CHARACTER SET utf8mb4"
if ($LASTEXITCODE) { throw '无法创建隔离库' }
Write-Host "本次隔离库 $db，退出后保留。"
function Invoke-DemoSql([string]$Sql) {
    if ($Sql -match '(?im)^\s*USE\s+|fishery_dev|DROP\s+DATABASE') { throw '初始化脚本不可切换数据库' }
    $Sql | mysql @mysqlArgs $db
    if ($LASTEXITCODE) { throw '演练库初始化失败' }
}
foreach ($i in 1..20) {
    $script = Get-Item ("$root/deploy/{0:D2}_*.sql" -f $i)
    Invoke-DemoSql (Get-Content -LiteralPath $script.FullName -Raw)
}
Invoke-DemoSql @"
UPDATE account SET login=concat('demo_',login),password_hash='$hash'
WHERE login IN ('owner','staff','west');
INSERT INTO chunk(id,doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT 901,id,'CLAUSE',901,'演练条款','教学场景中，进入模拟禁区后须核实并整改。','{}','{"simulation":true}'
FROM doc_version WHERE doc_code='M04-TRAINING' AND revision=1;
INSERT INTO fence(code,revision,kind,name,geojson,valid_from) VALUES
('DEMO-WORK',1,'WORK','演练作业区','{"type":"Polygon","coordinates":[[[108,20],[111,20],[111,21],[108,21],[108,20]]]}','2025-01-01');
INSERT INTO vessel_zone(vessel_id,fence_id,max_distance_m) VALUES(1,last_insert_id(),100000);
"@
$env:MYSQL_PWD = $null
$env:FISH_DB_URL = "jdbc:mysql://127.0.0.1:3306/${db}?characterEncoding=UTF-8&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true"
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:SERVER_PORT = '18080'
$env:FISH_BIND_ADDRESS = '127.0.0.1'
$env:FISHERY_MILVUS_COLLECTION = $db
$env:MINIO_BUCKET = $db.Replace('_','-')
foreach ($key in 'DEEPSEEK_API_KEY','MINERU_API_TOKEN','DASHSCOPE_API_KEY','ali_api','FISH_AMAP_KEY','FISH_AMAP_SECURITY_CODE') {
    [Environment]::SetEnvironmentVariable($key,$null,'Process')
}
$test = Start-ThreadJob -StreamingHost $Host -ArgumentList $PSScriptRoot,$db,$user -ScriptBlock {
    param($folder,$database,$login)
    $OutputEncoding = [Text.UTF8Encoding]::new($false)
    for ($i=0;$i -lt 150;$i++) {
        try {
            Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/csrf' -TimeoutSec 2 -NoProxy | Out-Null
            node "$folder/flow.mjs" 2>&1 | ForEach-Object { Write-Host $_ }
            if ($LASTEXITCODE) { Write-Host '业务演练未通过，请检查以上断言。' -ForegroundColor Red; return }
            try {
                $env:MYSQL_PWD = $env:FISH_DB_PASSWORD
                $issues = Get-Content "$folder/check.sql" -Raw | mysql --host=127.0.0.1 --port=3306 "--user=$login" --default-character-set=utf8mb4 -N $database
                if ($LASTEXITCODE -or $issues) { Write-Host "数据核对失败 $issues" -ForegroundColor Red; return }
            } finally { $env:MYSQL_PWD = $null }
            Write-Host '数据核对通过，演练就绪，可登录 demo_staff / demo_owner / demo_west。' -ForegroundColor Green
            return
        } catch [Microsoft.PowerShell.Commands.HttpResponseException] {
            Start-Sleep 1
        } catch [System.Net.Http.HttpRequestException] {
            Start-Sleep 1
        }
    }
    Write-Host '等待演练服务超时' -ForegroundColor Red
}
Push-Location "$root/server"
try { mvn -B -ntp spring-boot:run }
finally { Pop-Location; Stop-Job $test; Remove-Job $test }
