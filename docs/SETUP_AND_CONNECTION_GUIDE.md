# Apex Connect – Complete Setup & Connection Guide (Android + Windows)

## 1. Prerequisites
- **Android Phone:** Install the Apex Connect APK exported from AI Studio (or built via Gradle).
- **Windows 10/11 PC:** Install [.NET 8 Desktop SDK](https://dotnet.microsoft.com/download/dotnet/8.0) once (or publish the standalone `.exe` with `windows\Publish-WindowsApp.ps1`).
- **Network:** Connect both your Android phone and Windows PC to the **same local Wi-Fi router** (or connect the PC to your phone's Mobile Hotspot).

---

## 2. Start Apex Connect Desktop on Windows
1. Open the `windows` folder from your exported project.
2. Double-click **`Run-ApexConnect.bat`** (or build a standalone `.exe` via PowerShell: `.\Publish-WindowsApp.ps1`).
3. Verify your active Wi-Fi/Ethernet IPv4 address is selected in the **Active LAN IPv4 Interface** dropdown (for example, `192.168.1.42`).
4. **First-Time Firewall Step (Required on Windows):**
   - In Windows Settings → Network & Internet → Wi-Fi, ensure your home/work Wi-Fi profile is set to **Private network**.
   - Right-click **`Configure-PrivateFirewall.ps1`** → **Run with PowerShell (as Administrator)** to allow TCP `51420–51421` and UDP `51422` strictly on Private LAN.

---

## 3. Pair & Connect Android to Windows (3 Easy Ways)

### Option A: Automatic LAN Discovery (Fastest)
1. Open **Apex Connect** on Android → tap **Devices** → **Scan LAN**.
2. Your Windows PC appears under **Nearby Discovered** within a few seconds.
3. Tap **Pair**. Both Android and Windows display the **exact same 6-digit SAS code**.
4. Click **Codes Match • Approve & Pair** on Windows, then tap **Codes Match • Pair** on Android.
5. Android connects automatically!

### Option B: Manual LAN IP (Works even if router blocks UDP broadcast)
1. On Android → **Devices** → **Manual IP**.
2. Enter the **LAN IP Address** shown in Apex Connect Desktop (e.g., `192.168.1.42`), port `51420`. Leave fingerprint blank to verify live via SAS.
3. Tap **Connect & Verify SAS**. Confirm the matching 6-digit code on Windows and Android.

### Option C: 180-Second Pairing Invitation JSON
1. Click **Copy Invitation JSON** in Apex Connect Desktop.
2. On Android → **Devices** → **Pair Invitation** → paste the JSON → **Verify Invitation** → **Codes Match • Pair**.

---

## 4. Enable Optional Capabilities
Apex Connect enforces **deny-by-default** security:
- On **Windows Desktop** → **Paired Devices & Permissions**, check the capabilities you want your phone to control (e.g., **Remote Mouse/Keyboard**, **Developer Builds**, **Folder Sync**).
- On **Android** → **Devices** → **Capabilities**, enable matching permissions for your PC.
- For **Developer Workstation** or **Folder Sync**, authorize your Windows project/sync folder once under **Files & Folder Sync → Authorize Folder**.

---

## 5. Quick Troubleshooting
- **"Could not reach Windows PC at IP:51420"**:
  1. Confirm Windows Wi-Fi is set to **Private** (not Public) and run `Configure-PrivateFirewall.ps1`.
  2. Check that your Windows IP dropdown selected your real Wi-Fi/Ethernet adapter (not WSL/Hyper-V/VPN).
  3. On Android → **Security → Network Diagnostics**, enter your PC's LAN IP and tap **Run Diagnostics** to test live TCP 51420 reachability.
- **Router AP Isolation:** Some guest/hotel Wi-Fi routers block device-to-device traffic. Using your Android phone's Wi-Fi Hotspot bypasses router isolation immediately.
