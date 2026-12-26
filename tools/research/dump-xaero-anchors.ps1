#requires -Version 5.1
<#
Read-only anchor dump for the Xaero 26.2 hook report (docs/research/xaero-26.2-hooks.md).

Prints the method descriptors, field names and bytecode anchors the report relies on, so the
report can be re-verified after a Xaero update. Writes nothing.

Usage (from the repo root):
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\research\dump-xaero-anchors.ps1
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\research\dump-xaero-anchors.ps1 -JavaHome 'D:\java'
#>
param(
    [string]$JavaHome = 'D:\java',
    [string]$WmJar  = 'libs\xaeroworldmap-fabric-26.2-1.47.2.jar',
    [string]$MmJar  = 'libs\xaerominimap-fabric-26.2-26.6.2.jar',
    [string]$LibJar = 'libs\xaerolib-fabric-26.2-1.8.5.jar'
)

$ErrorActionPreference = 'Stop'
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')
Push-Location $repoRoot
try {
    $javap = Join-Path $JavaHome 'bin\javap.exe'
    if (-not (Test-Path $javap)) { throw "javap not found: $javap" }
    foreach ($j in @($WmJar, $MmJar, $LibJar)) {
        if (-not (Test-Path $j)) { throw "jar not found: $j (run from the repo root)" }
    }

    function Section([string]$title) {
        Write-Host ''
        Write-Host ("=== " + $title + " " + ('=' * [Math]::Max(0, 74 - $title.Length))) -ForegroundColor Cyan
    }
    function Javap([string]$jar, [string]$class, [string[]]$patterns) {
        & $javap -p -s -classpath $jar $class | Select-String -Pattern $patterns
    }

    Section 'GuiMap: fields and hook descriptors'
    Javap $WmJar 'xaero.map.gui.GuiMap' @(
        'private double (cameraX|cameraZ|screenScale|scale|userScale);',
        'private static double destScale;',
        'extractRenderState|renderPreDropdown|mouseClicked|mouseReleased|mouseScrolled|keyPressed|charTyped|init\(\)'
    )

    Section 'GuiMap.extractRenderState: anchors (bytecode offsets)'
    & $javap -c -p -classpath $WmJar 'xaero.map.gui.GuiMap' |
        Select-String 'bindAsMainTarget|bindDefaultFramebuffer|addGuiElement|MapElementRenderHandler.render|MultiTextureRenderTypeRendererProvider.draw|ScreenBase.extractRenderState'

    Section 'GuiMap: button geometry (source lines, GUI units)'
    Select-String -Path 'reference\xaero-wm-src\xaero\map\gui\GuiMap.java' -Pattern 'new GuiTexturedButton|guiTextures, this.width - 34' -Context 0,2

    Section 'ScreenBase.extractRenderState call order (javap)'
    & $javap -c -p -classpath $LibJar 'xaero.lib.client.gui.ScreenBase' |
        Select-String 'handleRefresh|Screen.extractRenderState|renderPreDropdown|DropDownWidget.extractRenderState|openDropdown'

    Section 'GuiRenderUtil (moved to xaero.lib)'
    Javap $LibJar 'xaero.lib.client.render.util.GuiRenderUtil' @('flushGUI|submitBlit')
    Write-Host 'world-map jar GuiRenderUtil entries (expected: none):'
    & (Join-Path $JavaHome 'bin\jar.exe') tf $WmJar | Select-String 'GuiRenderUtil'

    Section 'Minimap: PIP / renderer descriptors'
    Javap $MmJar 'xaero.hud.minimap.module.MinimapRenderer' @('render|descriptor')
    Javap $MmJar 'xaero.common.minimap.render.MinimapRenderer' @('renderMinimap|renderOutsidePip|renderChunks|descriptor')
    & $javap -v -p -classpath $MmJar 'xaero.hud.minimap.module.MinimapRenderer' | Select-String 'ACC_BRIDGE|ACC_SYNTHETIC'

    Section 'Minimap: renderMinimap order (renderChunks then frame)'
    & $javap -c -p -classpath $MmJar 'xaero.common.minimap.render.MinimapRenderer' |
        Select-String 'renderChunks|drawMyTexturedModalRect|drawTexturedElipseInsideRectangle|renderOutsidePip'

    Section 'Minimap: ModuleRenderContext / zoom / shape'
    Javap $MmJar 'xaero.hud.render.module.ModuleRenderContext' @('public')
    Javap $MmJar 'xaero.common.minimap.MinimapProcessor' @('getMinimapZoom|getTargetZoom|updateZoom|instantZoom|isEnlargedMap|getMinimapSize')
    Javap $MmJar 'xaero.hud.minimap.common.config.option.MinimapProfiledConfigOptions' @('SHAPE')

    Section '26.2 GUI blit + texture API'
    $clientJar = 'D:\something\.gradle-home\caches\fabric-loom\minecraftMaven\net\minecraft\minecraft-clientonly-deobf\26.2\minecraft-clientonly-deobf-26.2.jar'
    if (Test-Path $clientJar) {
        Javap $clientJar 'net.minecraft.client.gui.GuiGraphicsExtractor' @('public void blit|pose\(\)|nextStratum|enableScissor|disableScissor')
        Javap $clientJar 'net.minecraft.client.renderer.RenderPipelines' @('GUI_TEXTURED|GUI_TEXTURED_PREMULTIPLIED_ALPHA')
        Javap $clientJar 'net.minecraft.client.renderer.texture.DynamicTexture' @('public')
    } else {
        Write-Warning "Minecraft 26.2 jar not at $clientJar - skipping vanilla API section."
    }
}
finally {
    Pop-Location
}
