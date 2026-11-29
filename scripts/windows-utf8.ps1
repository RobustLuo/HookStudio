# Enable process-local UTF-8 for the app and its private Java launcher.
# Java's Windows launcher otherwise converts Unicode command lines through CP_ACP.
param([Parameter(Mandatory=$true)][string]$Image)
$ErrorActionPreference = 'Stop'
$mtCommand = Get-Command mt.exe -ErrorAction SilentlyContinue
if ($mtCommand) { $mt = $mtCommand.Source }
else {
    $kits = Join-Path ${env:ProgramFiles(x86)} 'Windows Kits\10\bin'
    $mt = Get-ChildItem "$kits\*\x64\mt.exe" -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (!$mt) { throw 'Install Windows SDK (Manifest Tool mt.exe) to build Unicode-safe Windows launchers.' }
$java = @(Get-ChildItem -LiteralPath $Image -Filter java.exe -Recurse)
if ($java.Count -ne 1) { throw "Expected one bundled java.exe, found $($java.Count)" }
$targets = @((Join-Path $Image 'HookStudio.exe'), $java[0].FullName)
foreach ($target in $targets) {
    $manifest = Join-Path ([IO.Path]::GetTempPath()) (('hookstudio-' + [guid]::NewGuid()) + '.manifest')
    $patched = "$target.utf8-$([guid]::NewGuid()).exe"
    try {
        # jpackage may mark launchers read-only. Work on an independent copy so
        # neither a shared source binary nor a failed resource update is mutated.
        [IO.File]::Copy($target, $patched)
        (Get-Item -LiteralPath $patched).IsReadOnly = $false
        & $mt -nologo "-inputresource:$target;#1" "-out:$manifest"
        if ($LASTEXITCODE -ne 0) { throw "Cannot extract manifest: $target" }
        [xml]$xml = [IO.File]::ReadAllText($manifest)
        $ns = New-Object Xml.XmlNamespaceManager($xml.NameTable)
        $ns.AddNamespace('asm3', 'urn:schemas-microsoft-com:asm.v3')
        $ns.AddNamespace('ws19', 'http://schemas.microsoft.com/SMI/2019/WindowsSettings')
        $application = $xml.SelectSingleNode('/assembly/asm3:application', $ns)
        if (!$application) {
            # Root assembly belongs to asm.v1; select by local-name to preserve its namespace.
            $application = $xml.SelectSingleNode('/*[local-name()="assembly"]/asm3:application', $ns)
        }
        if (!$application) {
            $application = $xml.CreateElement('application', 'urn:schemas-microsoft-com:asm.v3')
            [void]$xml.DocumentElement.AppendChild($application)
        }
        $settings = $application.SelectSingleNode('asm3:windowsSettings', $ns)
        if (!$settings) {
            $settings = $xml.CreateElement('windowsSettings', 'urn:schemas-microsoft-com:asm.v3')
            [void]$application.AppendChild($settings)
        }
        $codePage = $settings.SelectSingleNode('ws19:activeCodePage', $ns)
        if (!$codePage) {
            $codePage = $xml.CreateElement('activeCodePage', 'http://schemas.microsoft.com/SMI/2019/WindowsSettings')
            [void]$settings.AppendChild($codePage)
        }
        $codePage.InnerText = 'UTF-8'
        $settingsWriter = New-Object Xml.XmlWriterSettings
        $settingsWriter.Encoding = New-Object Text.UTF8Encoding($false)
        $settingsWriter.Indent = $true
        $writer = [Xml.XmlWriter]::Create($manifest, $settingsWriter)
        try { $xml.Save($writer) } finally { $writer.Dispose() }
        & $mt -nologo -manifest $manifest "-outputresource:$patched;#1"
        if ($LASTEXITCODE -ne 0) { throw "Cannot update manifest: $target" }
        (Get-Item -LiteralPath $target).IsReadOnly = $false
        Move-Item -LiteralPath $patched -Destination $target -Force
        Write-Host "Enabled UTF-8 process code page: $target"
    } finally { Remove-Item -LiteralPath $manifest, $patched -Force -ErrorAction SilentlyContinue }
}
