$ErrorActionPreference = 'Stop'
$repo = Join-Path $HOME '.m2/repository'
$paths = @('com/mysql/mysql-connector-j','org/springframework/security/spring-security-crypto','org/springframework/spring-jcl')
$jars = foreach($path in $paths){
    $artifact = Split-Path $path -Leaf
    $jar = Get-ChildItem -Path "$repo/$path/*/$artifact-*.jar" |
        Where-Object { $_.Name -match '-[0-9]+\.[0-9]+\.[0-9]+\.jar$' -and ($artifact -ne 'spring-security-crypto' -or $_.Name -match '-6\.') } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if(!$jar){ throw "Missing $artifact. Run mvn package under server first." }
    $jar.FullName
}
& java '-Dfile.encoding=UTF-8' --class-path ($jars -join ';') "$PSScriptRoot/InitAdmin.java" @args
if($LASTEXITCODE -ne 0){throw 'Initialization did not finish. See the message above.'}
