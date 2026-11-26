param([int]$Porta = 8443)
$ErrorActionPreference = 'Stop'

$base = Split-Path -Parent $MyInvocation.MyCommand.Path
$candidatos = @()
if ($env:JAVA_HOME) { $candidatos += Join-Path $env:JAVA_HOME 'bin' }
$candidatos += 'C:\Program Files\Android\Android Studio\jbr\bin'
$java = $null
$keytool = $null
foreach ($bin in $candidatos) {
    $javaExe = Join-Path $bin 'java.exe'
    $keytoolExe = Join-Path $bin 'keytool.exe'
    if ((Test-Path -LiteralPath $javaExe) -and (Test-Path -LiteralPath $keytoolExe)) {
        $java = $javaExe
        $keytool = $keytoolExe
        break
    }
}
if (-not $java) {
    $java = (Get-Command java.exe -ErrorAction SilentlyContinue).Source
    $keytool = (Get-Command keytool.exe -ErrorAction SilentlyContinue).Source
}
if (-not $java -or -not $keytool) { throw 'Instale um JDK 17 ou superior ou indique JAVA_HOME para o JDK do Android Studio.' }
if ($Porta -lt 1024 -or $Porta -gt 65535) { throw 'Informe uma porta de 1024 a 65535.' }

$endereco = (Read-Host 'IPv4 deste computador na rede da escola (consulte ipconfig)').Trim()
$enderecoValidado = $null
if ($endereco -notmatch '^\d{1,3}(\.\d{1,3}){3}$' -or -not [Net.IPAddress]::TryParse($endereco, [ref]$enderecoValidado)) {
    throw 'Digite o IPv4 da rede, por exemplo 192.168.1.10.'
}
if ($endereco -eq '0.0.0.0') { throw 'Informe o endereço de uma interface de rede específica.' }
$endereco = $enderecoValidado.ToString()
$dados = Join-Path $base 'passe-data'
$keystore = Join-Path $dados 'passe-tls.p12'
New-Item -ItemType Directory -Path $dados -Force | Out-Null
$senhaAnterior = $env:PASSE_TLS_PASSWORD
$senha = Read-Host 'Senha do certificado HTTPS (12 ou mais caracteres no primeiro uso)' -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($senha)
try {
    $env:PASSE_TLS_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    if (-not (Test-Path -LiteralPath $keystore)) {
        if ($env:PASSE_TLS_PASSWORD.Length -lt 12) { throw 'Crie uma senha de certificado com 12 ou mais caracteres.' }
        & $keytool -genkeypair -alias passe -keyalg RSA -keysize 3072 -validity 365 `
            -dname "CN=$endereco" -ext "SAN=IP:$endereco" -ext 'EKU=serverAuth' `
            -storetype PKCS12 -keystore $keystore '-storepass:env' PASSE_TLS_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Falha ao gerar o certificado HTTPS.' }
    }
    $bibliotecas = Join-Path $base 'lib\*'
    & $java -cp $bibliotecas br.com.passeescolar.server.PasseServer --bind $endereco --port $Porta --keystore $keystore --data $dados
    if ($LASTEXITCODE -ne 0) { throw 'O servidor encerrou com erro. Confira a senha, o IPv4 e a porta.' }
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    $senha.Dispose()
    if ($null -eq $senhaAnterior) { Remove-Item Env:PASSE_TLS_PASSWORD -ErrorAction SilentlyContinue }
    else { $env:PASSE_TLS_PASSWORD = $senhaAnterior }
}
