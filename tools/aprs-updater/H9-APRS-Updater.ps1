# H9 APRS Updater (English)
#
# Flashes a firmware .bin into the TIDRADIO TD-H9's APRS chip, the same way
# TIDRADIO's Upgrade.exe does. Written from scratch from that tool's
# behaviour; it contains none of its code.
#
#   Serial: 8 data bits, no parity, 1 stop bit, DTR and RTS on.
#           38400 baud by default.
#   Block:  "TID" 00 (n+5) 03 <offset u32 big-endian> <n data bytes> <sum8>
#           n = 128 (the last block may be shorter); offset counts from the
#           start of the file; sum8 = low byte of the sum of every byte from
#           the 00 after "TID" through the last data byte.
#           After each block the radio answers 7 bytes (byte 5 = 0x13).
#   Finish: "TID" 00 01 FF 00, answered with 7 bytes (byte 5 = 0x10).
#   Timeouts: 3 s per answer, as in Upgrade.exe.
#
# Run: right-click > Run with PowerShell, or use H9-APRS-Updater.bat.
# Test without a radio: pwsh -File H9-APRS-Updater.ps1 -SelfTest

param([switch]$SelfTest)

$BlockSize = 128

function New-BlockPacket([byte[]]$Data, [int]$Offset, [int]$Count) {
    $p = New-Object byte[] ($Count + 11)
    $p[0] = 0x54; $p[1] = 0x49; $p[2] = 0x44      # "TID"
    $p[3] = 0x00
    $p[4] = [byte](($Count + 5) -band 0xFF)
    $p[5] = 0x03
    $p[6] = [byte](($Offset -shr 24) -band 0xFF)
    $p[7] = [byte](($Offset -shr 16) -band 0xFF)
    $p[8] = [byte](($Offset -shr 8) -band 0xFF)
    $p[9] = [byte]($Offset -band 0xFF)
    [Array]::Copy($Data, $Offset, $p, 10, $Count)
    $sum = 0
    for ($i = 3; $i -le $Count + 9; $i++) { $sum += $p[$i] }
    $p[$Count + 10] = [byte]($sum -band 0xFF)
    return ,$p
}

function Read-Answer($Port, [int]$Count, [int]$TimeoutMs) {
    # Wait until $Count bytes are available, like Upgrade.exe; $null on timeout.
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($Port.BytesToRead -lt $Count) {
        if ($sw.ElapsedMilliseconds -ge $TimeoutMs) { return $null }
        Start-Sleep -Milliseconds 5
        if ($script:Gui) { [System.Windows.Forms.Application]::DoEvents() }
    }
    $buf = New-Object byte[] $Count
    $got = 0
    while ($got -lt $Count) { $got += $Port.Read($buf, $got, $Count - $got) }
    return ,$buf
}

function Hex([byte[]]$b) { ($b | ForEach-Object { $_.ToString('X2') }) -join ' ' }

# Callback parameters are named OnLog/OnProgress on purpose: PowerShell names are
# case-insensitive and dynamically scoped, so `$Log` here would hide the log box.
function Invoke-AprsUpdate($Port, [byte[]]$Data, [scriptblock]$OnLog, [scriptblock]$OnProgress) {
    $Port.DiscardInBuffer()
    $total = $Data.Length
    $offset = 0
    $blocks = [Math]::Ceiling($total / $BlockSize)
    $n = 0
    & $OnLog ("Sending {0} bytes in {1} blocks..." -f $total, $blocks)
    while ($offset -lt $total) {
        $count = [Math]::Min($BlockSize, $total - $offset)
        $pkt = New-BlockPacket $Data $offset $count
        $Port.Write($pkt, 0, $pkt.Length)
        $ans = Read-Answer $Port 7 3000
        if ($null -eq $ans) {
            & $OnLog ("No answer to the block at offset {0}. The update did not finish." -f $offset)
            return $false
        }
        if ($ans[5] -ne 0x13) {
            # Upgrade.exe accepts any 7-byte answer; note it and carry on the same way.
            & $OnLog ("Block at offset {0}: unexpected answer {1}" -f $offset, (Hex $ans))
        }
        $offset += $count
        $n++
        & $OnProgress $n ($blocks + 1)
    }
    & $OnLog "All blocks sent. Finishing..."
    $exit = [byte[]](0x54, 0x49, 0x44, 0x00, 0x01, 0xFF, 0x00)
    $Port.Write($exit, 0, $exit.Length)
    $ans = Read-Answer $Port 7 3000
    if ($null -eq $ans -or $ans[5] -ne 0x10) {
        $txt = 'none'
        if ($null -ne $ans) { $txt = Hex $ans }
        & $OnLog ("The radio did not confirm the finish (answer: {0})." -f $txt)
        return $false
    }
    & $OnProgress ($blocks + 1) ($blocks + 1)
    & $OnLog "Update complete. Restart the radio and check Radio Info -> APRS FW."
    return $true
}

# ---------------------------------------------------------------- self-test
if ($SelfTest) {
    # A pretend radio: checks each block and answers like the real one.
    class FakeRadio {
        [System.Collections.Generic.List[byte]]$Out = [System.Collections.Generic.List[byte]]::new()
        [byte[]]$Flash = [byte[]]::new(65536)
        [int]$Written = 0
        [bool]$Done = $false
        [string]$Error = ''
        [int]$BytesToRead = 0
        [void] DiscardInBuffer() { $this.Out.Clear(); $this.BytesToRead = 0 }
        [int] Read([byte[]]$b, [int]$o, [int]$c) {
            $k = [Math]::Min($c, $this.Out.Count)
            for ($i = 0; $i -lt $k; $i++) { $b[$o + $i] = $this.Out[$i] }
            $this.Out.RemoveRange(0, $k); $this.BytesToRead = $this.Out.Count; return $k
        }
        [void] Write([byte[]]$b, [int]$o, [int]$c) {
            $p = $b[$o..($o + $c - 1)]
            if ($p[0] -ne 0x54 -or $p[1] -ne 0x49 -or $p[2] -ne 0x44 -or $p[3] -ne 0) { $this.Error = 'bad header'; return }
            if ($p[4] -eq 1 -and $p[5] -eq 0xFF) { $this.Done = $true; $this.Answer(0x10); return }
            $n = $p[4] - 5
            if ($p[5] -ne 3 -or $c -ne $n + 11) { $this.Error = 'bad length'; return }
            $sum = 0; for ($i = 3; $i -le $n + 9; $i++) { $sum += $p[$i] }
            if (($sum -band 0xFF) -ne $p[$n + 10]) { $this.Error = 'bad checksum'; return }
            $off = ([int]$p[6] -shl 24) -bor ([int]$p[7] -shl 16) -bor ([int]$p[8] -shl 8) -bor [int]$p[9]
            for ($i = 0; $i -lt $n; $i++) { $this.Flash[$off + $i] = $p[10 + $i] }
            $this.Written = [Math]::Max($this.Written, $off + $n)
            $this.Answer(0x13)
        }
        [void] Answer([byte]$status) {
            $this.Out.AddRange([byte[]](0x54, 0x49, 0x44, 0x00, 0x01, $status, 0x00))
            $this.BytesToRead = $this.Out.Count
        }
    }
    $fail = 0
    foreach ($len in 1, 127, 128, 129, 17304, 18672) {
        $data = New-Object byte[] $len
        (New-Object Random $len).NextBytes($data)
        $radio = [FakeRadio]::new()
        $ok = Invoke-AprsUpdate $radio $data { param($m) if ($env:H9DEBUG) { Write-Host $m } } { param($a, $b) }
        if ($env:H9DEBUG) { Write-Host "ok=$ok done=$($radio.Done) written=$($radio.Written) err=$($radio.Error)" }
        $same = -not (Compare-Object $data $radio.Flash[0..($len - 1)] -SyncWindow 0)
        $pass = $ok -and $radio.Done -and $same -and $radio.Written -eq $len -and $radio.Error -eq ''
        if (-not $pass) { $fail++ }
        Write-Output ("{0,6} bytes: {1}{2}" -f $len, $(if ($pass) { 'pass' } else { 'FAIL' }), $(if ($radio.Error) { " ($($radio.Error))" } else { '' }))
    }
    # log through a script-level box and a Write-Log function, as the window does
    $logBox = New-Object System.Text.StringBuilder
    function Write-Log($m) { [void]$logBox.AppendLine($m) }
    $radio = [FakeRadio]::new()
    $ok = Invoke-AprsUpdate $radio ([byte[]](1..300 | ForEach-Object { [byte]($_ -band 0xFF) })) { param($m) Write-Log $m } { param($a, $b) }
    $pass = $ok -and $logBox.ToString() -match 'Update complete'
    if (-not $pass) { $fail++ }
    Write-Output ("window-style logging: {0}" -f $(if ($pass) { 'pass' } else { 'FAIL' }))
    # one packet checked against a hand-built reference
    $d = [byte[]](1..200 | ForEach-Object { [byte]($_ -band 0xFF) })
    $p = New-BlockPacket $d 128 72
    $hdr = Hex $p[0..9]
    $expectHdr = '54 49 44 00 4D 03 00 00 00 80'
    $sum = (0x00 + 0x4D + 0x03 + 0x80 + ((129..200) | Measure-Object -Sum).Sum) -band 0xFF
    $pass = ($hdr -eq $expectHdr) -and ($p[-1] -eq $sum) -and ($p.Length -eq 83)
    if (-not $pass) { $fail++ }
    Write-Output ("reference packet: {0} ({1} ... {2:X2})" -f $(if ($pass) { 'pass' } else { 'FAIL' }), $hdr, $p[-1])
    exit $fail
}

# ---------------------------------------------------------------- window
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()
$script:Gui = $true

$form = New-Object System.Windows.Forms.Form
$form.Text = 'H9 APRS Updater'
$form.ClientSize = New-Object System.Drawing.Size(480, 330)
$form.FormBorderStyle = 'FixedDialog'
$form.MaximizeBox = $false
$form.StartPosition = 'CenterScreen'

function Add-Label($text, $x, $y) {
    $l = New-Object System.Windows.Forms.Label
    $l.Text = $text; $l.Location = New-Object System.Drawing.Point($x, ($y + 4)); $l.AutoSize = $true
    $form.Controls.Add($l)
}

Add-Label 'COM port' 12 12
$cbPort = New-Object System.Windows.Forms.ComboBox
$cbPort.DropDownStyle = 'DropDownList'
$cbPort.Location = New-Object System.Drawing.Point(90, 12); $cbPort.Width = 120
$form.Controls.Add($cbPort)

Add-Label 'Baud rate' 240 12
$cbBaud = New-Object System.Windows.Forms.ComboBox
$cbBaud.DropDownStyle = 'DropDownList'
$cbBaud.Location = New-Object System.Drawing.Point(310, 12); $cbBaud.Width = 90
[void]$cbBaud.Items.AddRange(@('9600', '19200', '38400', '57600', '115200'))
$cbBaud.SelectedIndex = 2
$form.Controls.Add($cbBaud)

$btnRefresh = New-Object System.Windows.Forms.Button
$btnRefresh.Text = 'Refresh'; $btnRefresh.Location = New-Object System.Drawing.Point(410, 11); $btnRefresh.Width = 60
$form.Controls.Add($btnRefresh)

Add-Label 'Firmware' 12 48
$tbFile = New-Object System.Windows.Forms.TextBox
$tbFile.Location = New-Object System.Drawing.Point(90, 48); $tbFile.Width = 310; $tbFile.ReadOnly = $true
$form.Controls.Add($tbFile)
$btnBrowse = New-Object System.Windows.Forms.Button
$btnBrowse.Text = 'Browse...'; $btnBrowse.Location = New-Object System.Drawing.Point(410, 47); $btnBrowse.Width = 60
$form.Controls.Add($btnBrowse)

$lblSize = New-Object System.Windows.Forms.Label
$lblSize.Location = New-Object System.Drawing.Point(90, 76); $lblSize.AutoSize = $true
$form.Controls.Add($lblSize)

$bar = New-Object System.Windows.Forms.ProgressBar
$bar.Location = New-Object System.Drawing.Point(12, 100); $bar.Size = New-Object System.Drawing.Size(458, 20)
$form.Controls.Add($bar)

$logBox = New-Object System.Windows.Forms.TextBox
$logBox.Multiline = $true; $logBox.ReadOnly = $true; $logBox.ScrollBars = 'Vertical'
$logBox.Location = New-Object System.Drawing.Point(12, 128); $logBox.Size = New-Object System.Drawing.Size(458, 150)
$logBox.Text = "1. Radio off. Hold PTT + 7 and turn it on (screen: APRS Update).`r`n" +
            "2. Connect the side USB-C port. Pick its COM port and the .bin file.`r`n" +
            "3. Click Update and wait. Don't unplug until it says complete.`r`n"
$form.Controls.Add($logBox)

$btnUpdate = New-Object System.Windows.Forms.Button
$btnUpdate.Text = 'Update'; $btnUpdate.Location = New-Object System.Drawing.Point(12, 290); $btnUpdate.Size = New-Object System.Drawing.Size(120, 30)
$form.Controls.Add($btnUpdate)
$btnClose = New-Object System.Windows.Forms.Button
$btnClose.Text = 'Close'; $btnClose.Location = New-Object System.Drawing.Point(350, 290); $btnClose.Size = New-Object System.Drawing.Size(120, 30)
$form.Controls.Add($btnClose)

function Write-Log($m) { $logBox.AppendText("$m`r`n"); [System.Windows.Forms.Application]::DoEvents() }

function Update-Ports {
    $keep = $cbPort.Text
    $cbPort.Items.Clear()
    $names = [System.IO.Ports.SerialPort]::GetPortNames() | Sort-Object -Unique
    foreach ($n in $names) { [void]$cbPort.Items.Add($n) }
    if ($names -contains $keep) { $cbPort.Text = $keep } elseif ($cbPort.Items.Count) { $cbPort.SelectedIndex = 0 }
}
Update-Ports
$btnRefresh.Add_Click({ Update-Ports })
# re-scan whenever the list is opened, so a radio plugged in later shows up
$cbPort.Add_DropDown({ Update-Ports })

$btnBrowse.Add_Click({
    $dlg = New-Object System.Windows.Forms.OpenFileDialog
    $dlg.Filter = 'Firmware (*.bin)|*.bin|All files (*.*)|*.*'
    if ($dlg.ShowDialog() -eq 'OK') {
        $tbFile.Text = $dlg.FileName
        $lblSize.Text = '{0:N0} bytes' -f (Get-Item $dlg.FileName).Length
    }
})

$btnClose.Add_Click({ $form.Close() })

$btnUpdate.Add_Click({
    if (-not $cbPort.Text) { Write-Log 'No COM port. Put the radio in APRS Update mode, connect it, then click Refresh.'; return }
    if (-not $tbFile.Text -or -not (Test-Path $tbFile.Text)) { Write-Log 'Choose a firmware .bin file first.'; return }
    $data = [System.IO.File]::ReadAllBytes($tbFile.Text)
    if ($data.Length -eq 0) { Write-Log 'That file is empty.'; return }
    $btnUpdate.Enabled = $false; $btnClose.Enabled = $false
    $bar.Value = 0
    $sp = New-Object System.IO.Ports.SerialPort($cbPort.Text, [int]$cbBaud.Text, 'None', 8, 'One')
    $sp.DtrEnable = $true; $sp.RtsEnable = $true
    $sp.ReadTimeout = 1000; $sp.WriteTimeout = 3000
    try {
        $sp.Open()
        Write-Log ("Opened {0} at {1} baud. File: {2}" -f $cbPort.Text, $cbBaud.Text, (Split-Path $tbFile.Text -Leaf))
        $ok = Invoke-AprsUpdate $sp $data { param($m) Write-Log $m } {
            param($done, $all)
            $bar.Maximum = $all; $bar.Value = [Math]::Min($done, $all)
            [System.Windows.Forms.Application]::DoEvents()
        }
        if ($ok) {
            [void][System.Windows.Forms.MessageBox]::Show('Update complete.', 'H9 APRS Updater')
        } else {
            [void][System.Windows.Forms.MessageBox]::Show(
                "The update did not finish.`n`nKeep the radio in APRS Update mode and try again. If it keeps failing, flash the stock APRS-1.0.15.bin.",
                'H9 APRS Updater', 'OK', 'Warning')
        }
    } catch {
        Write-Log ("Error: {0}" -f $_.Exception.Message)
    } finally {
        if ($sp.IsOpen) { $sp.Close() }
        $sp.Dispose()
        $btnUpdate.Enabled = $true; $btnClose.Enabled = $true
    }
})

[void]$form.ShowDialog()
