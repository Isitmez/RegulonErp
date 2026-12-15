# Draws the REGULON mark (same geometry as Icons.mark(): 24x24 units, blue -> green gradient) into regulon.ico.
# Run again only if the logo changes; the generated icon is committed next to this script.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$output = Join-Path $PSScriptRoot 'regulon.ico'
$sizes = 16, 24, 32, 48, 64, 128, 256
$pngs = foreach ($size in $sizes) {
    $bitmap = New-Object System.Drawing.Bitmap $size, $size, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bitmap)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.ScaleTransform($size / 24.0, $size / 24.0)
    $blue = [System.Drawing.ColorTranslator]::FromHtml('#1E5EFF'); $green = [System.Drawing.ColorTranslator]::FromHtml('#12C48B')
    $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush ([System.Drawing.PointF]::new(0, 0)), ([System.Drawing.PointF]::new(24, 24)), $blue, $green
    # Small icons get slightly thicker strokes so the mark stays readable at 16 px.
    $width = if ($size -le 24) { 2.2 } else { 1.8 }
    $ringBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush ([System.Drawing.PointF]::new(0, 0)), ([System.Drawing.PointF]::new(24, 24)), ([System.Drawing.Color]::FromArgb(115, $blue)), ([System.Drawing.Color]::FromArgb(115, $green))
    $ring = New-Object System.Drawing.Pen $ringBrush, $width
    $g.DrawEllipse($ring, 3, 3, 18, 18)
    $pen = New-Object System.Drawing.Pen $brush, $width
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round; $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    foreach ($end in @(@(12, 3), @(4.2, 16.5), @(19.8, 16.5))) { $g.DrawLine($pen, 12, 12, $end[0], $end[1]) }
    foreach ($c in @(@(12, 3, 2.6), @(4.2, 16.5, 2.6), @(19.8, 16.5, 2.6), @(12, 12, 2.2))) {
        $g.FillEllipse($brush, $c[0] - $c[2], $c[1] - $c[2], 2 * $c[2], 2 * $c[2])
    }
    $g.Dispose()
    $stream = New-Object System.IO.MemoryStream
    if ($size -ge 256) {
        $bitmap.Save($stream, [System.Drawing.Imaging.ImageFormat]::Png)
    } else {
        # Classic 32-bit DIB entry: BITMAPINFOHEADER, bottom-up BGRA pixels, then a 1-bit AND mask (all zero).
        $bw = New-Object System.IO.BinaryWriter $stream
        $bw.Write([uint32]40); $bw.Write([int32]$size); $bw.Write([int32]($size * 2)); $bw.Write([uint16]1); $bw.Write([uint16]32)
        $bw.Write([uint32]0); $bw.Write([uint32]0); $bw.Write([int32]0); $bw.Write([int32]0); $bw.Write([uint32]0); $bw.Write([uint32]0)
        for ($y = $size - 1; $y -ge 0; $y--) {
            for ($x = 0; $x -lt $size; $x++) { $p = $bitmap.GetPixel($x, $y); $bw.Write([byte]$p.B); $bw.Write([byte]$p.G); $bw.Write([byte]$p.R); $bw.Write([byte]$p.A) }
        }
        $maskRow = [int]([math]::Ceiling($size / 32.0) * 4)
        $bw.Write((New-Object byte[] ($maskRow * $size)))
        $bw.Flush()
    }
    $bitmap.Dispose()
    , $stream.ToArray()
}
# ICO container: BMP entries for small sizes, PNG for 256 px (the standard Windows layout).
$file = New-Object System.IO.MemoryStream
$w = New-Object System.IO.BinaryWriter $file
$w.Write([uint16]0); $w.Write([uint16]1); $w.Write([uint16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $dim = if ($sizes[$i] -ge 256) { 0 } else { $sizes[$i] }
    $w.Write([byte]$dim); $w.Write([byte]$dim); $w.Write([byte]0); $w.Write([byte]0)
    $w.Write([uint16]1); $w.Write([uint16]32); $w.Write([uint32]$pngs[$i].Length); $w.Write([uint32]$offset)
    $offset += $pngs[$i].Length
}
foreach ($png in $pngs) { $w.Write($png) }
$w.Flush()
[System.IO.File]::WriteAllBytes($output, $file.ToArray())
Write-Host "Icon written: $output"
