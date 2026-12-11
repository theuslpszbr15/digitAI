# Digit PC: lets the Digit app on your phone see and control this computer over the local network.
# Start it with DigitPC.cmd (or: powershell -ExecutionPolicy Bypass -File DigitPC.ps1). Close the window to stop.
# Safety: only phones on the same local network can connect; each phone needs the 6-digit code shown here AND your
# "Sim" in a window on this PC; 5 wrong codes lock that address for 10 minutes; nothing keeps running after you close it.
param([int]$Port = 8766, [switch]$TestMode)

$ErrorActionPreference = 'Stop'
$source = @'
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace DigitPc {
    public static class Native {
        [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
        [DllImport("user32.dll")] public static extern int GetSystemMetrics(int index);
        [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
        [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT p);
        [DllImport("user32.dll")] public static extern void mouse_event(uint flags, int dx, int dy, int data, UIntPtr extra);
        [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
        [DllImport("user32.dll", SetLastError = true)] public static extern uint SendInput(uint count, INPUT[] inputs, int size);

        [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X; public int Y; }
        [StructLayout(LayoutKind.Sequential)] public struct MOUSEINPUT { public int dx; public int dy; public uint mouseData; public uint dwFlags; public uint time; public IntPtr dwExtraInfo; }
        [StructLayout(LayoutKind.Sequential)] public struct KEYBDINPUT { public ushort wVk; public ushort wScan; public uint dwFlags; public uint time; public IntPtr dwExtraInfo; }
        [StructLayout(LayoutKind.Explicit)] public struct InputUnion { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }
        [StructLayout(LayoutKind.Sequential)] public struct INPUT { public uint type; public InputUnion u; }
    }

    public static class Pc {
        public static int Width { get { return Native.GetSystemMetrics(0); } }
        public static int Height { get { return Native.GetSystemMetrics(1); } }

        static int X(double f) { return (int)Math.Round(Math.Max(0, Math.Min(1, f)) * (Width - 1)); }
        static int Y(double f) { return (int)Math.Round(Math.Max(0, Math.Min(1, f)) * (Height - 1)); }

        /** The primary screen as JPEG, at most maxWidth wide, with a ring where the mouse is. Null when Windows hides it (lock screen, UAC). */
        public static byte[] Capture(int maxWidth, long quality) {
            int w = Width, h = Height;
            try {
                using (Bitmap full = new Bitmap(w, h)) {
                    using (Graphics g = Graphics.FromImage(full)) {
                        g.CopyFromScreen(0, 0, 0, 0, new Size(w, h));
                        Native.POINT p;
                        if (Native.GetCursorPos(out p)) {
                            int r = Math.Max(8, w / 160);
                            using (Pen pen = new Pen(Color.FromArgb(230, 110, 168, 254), Math.Max(2, r / 3))) g.DrawEllipse(pen, p.X - r, p.Y - r, r * 2, r * 2);
                        }
                    }
                    Bitmap shot = full;
                    if (w > maxWidth) shot = new Bitmap(full, new Size(maxWidth, (int)((long)h * maxWidth / w)));
                    try {
                        ImageCodecInfo jpeg = null;
                        foreach (ImageCodecInfo c in ImageCodecInfo.GetImageEncoders()) if (c.MimeType == "image/jpeg") jpeg = c;
                        EncoderParameters ep = new EncoderParameters(1);
                        ep.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
                        using (MemoryStream ms = new MemoryStream()) { shot.Save(ms, jpeg, ep); return ms.ToArray(); }
                    } finally { if (shot != full) shot.Dispose(); }
                }
            } catch (Exception) { return null; }
        }

        static uint Down(string b) { return b == "right" ? 0x0008u : b == "middle" ? 0x0020u : 0x0002u; }
        static uint Up(string b) { return b == "right" ? 0x0010u : b == "middle" ? 0x0040u : 0x0004u; }

        public static void Click(double fx, double fy, string button, bool twice) {
            Native.SetCursorPos(X(fx), Y(fy));
            Thread.Sleep(30);
            for (int i = 0; i < (twice ? 2 : 1); i++) {
                Native.mouse_event(Down(button), 0, 0, 0, UIntPtr.Zero);
                Native.mouse_event(Up(button), 0, 0, 0, UIntPtr.Zero);
                if (twice) Thread.Sleep(60);
            }
        }

        public static void Move(double fx, double fy) { Native.SetCursorPos(X(fx), Y(fy)); }

        public static void Drag(double x1, double y1, double x2, double y2) {
            Native.SetCursorPos(X(x1), Y(y1));
            Thread.Sleep(30);
            Native.mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero);
            for (int i = 1; i <= 12; i++) {
                Native.SetCursorPos(X(x1 + (x2 - x1) * i / 12.0), Y(y1 + (y2 - y1) * i / 12.0));
                Thread.Sleep(15);
            }
            Native.mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero);
        }

        /** Positive notches scroll up, negative down; at (fx, fy) when given. */
        public static void Scroll(int notches, double fx, double fy) {
            if (fx >= 0 && fy >= 0) Native.SetCursorPos(X(fx), Y(fy));
            Native.mouse_event(0x0800, 0, 0, Math.Max(-20, Math.Min(20, notches)) * 120, UIntPtr.Zero);
        }

        /** Any text, accents and emoji included, typed as Unicode key presses. New lines press Enter. */
        public static void Type(string text) {
            foreach (char ch in text) {
                if (ch == '\r') continue;
                if (ch == '\n') { Key("enter"); continue; }
                Native.INPUT[] inputs = new Native.INPUT[2];
                inputs[0].type = 1; inputs[0].u.ki.wScan = ch; inputs[0].u.ki.dwFlags = 0x0004;
                inputs[1].type = 1; inputs[1].u.ki.wScan = ch; inputs[1].u.ki.dwFlags = 0x0004 | 0x0002;
                Native.SendInput(2, inputs, Marshal.SizeOf(typeof(Native.INPUT)));
                Thread.Sleep(4);
            }
        }

        static readonly Dictionary<string, byte> Keys = new Dictionary<string, byte> {
            {"ctrl",0x11},{"control",0x11},{"alt",0x12},{"shift",0x10},{"win",0x5B},{"windows",0x5B},{"enter",0x0D},{"return",0x0D},
            {"tab",0x09},{"esc",0x1B},{"escape",0x1B},{"backspace",0x08},{"apagar",0x08},{"delete",0x2E},{"del",0x2E},{"space",0x20},{"espaco",0x20},
            {"up",0x26},{"down",0x28},{"left",0x25},{"right",0x27},{"home",0x24},{"end",0x23},{"pageup",0x21},{"pagedown",0x22},
            {"printscreen",0x2C},{"volumeup",0xAF},{"volumedown",0xAE},{"mute",0xAD},{"playpause",0xB3},{"next",0xB0},{"previous",0xB1}
        };
        static readonly HashSet<byte> Extended = new HashSet<byte> { 0x26, 0x28, 0x25, 0x27, 0x24, 0x23, 0x21, 0x22, 0x2E, 0x5B };

        static byte Vk(string name) {
            string n = name.Trim().ToLowerInvariant();
            byte vk;
            if (Keys.TryGetValue(n, out vk)) return vk;
            if (n.Length == 1 && char.IsLetterOrDigit(n[0])) return (byte)char.ToUpperInvariant(n[0]);
            if (n.Length >= 2 && n[0] == 'f') { int f; if (int.TryParse(n.Substring(1), out f) && f >= 1 && f <= 12) return (byte)(0x70 + f - 1); }
            throw new ArgumentException("tecla desconhecida: " + name);
        }

        /** "ctrl+c", "alt+tab", "win", "enter": presses in order and releases in reverse. */
        public static void Key(string combo) {
            List<byte> vks = new List<byte>();
            foreach (string part in combo.Split('+')) if (part.Trim().Length > 0) vks.Add(Vk(part));
            foreach (byte vk in vks) Native.keybd_event(vk, 0, Extended.Contains(vk) ? 1u : 0u, UIntPtr.Zero);
            Thread.Sleep(20);
            for (int i = vks.Count - 1; i >= 0; i--) Native.keybd_event(vks[i], 0, (Extended.Contains(vks[i]) ? 1u : 0u) | 2u, UIntPtr.Zero);
        }
    }

    public static class Server {
        static string code;
        static readonly object gate = new object();
        static readonly Dictionary<string, string> tokens = new Dictionary<string, string>();
        static readonly Dictionary<string, int> wrong = new Dictionary<string, int>();
        static readonly Dictionary<string, DateTime> locked = new Dictionary<string, DateTime>();
        static readonly JavaScriptSerializer json = new JavaScriptSerializer();
        static bool testMode;

        static string Random(int bytes) {
            byte[] b = new byte[bytes];
            using (RNGCryptoServiceProvider r = new RNGCryptoServiceProvider()) r.GetBytes(b);
            StringBuilder sb = new StringBuilder();
            foreach (byte x in b) sb.Append(x.ToString("x2"));
            return sb.ToString();
        }

        static string NewCode() {
            byte[] b = new byte[4];
            using (RNGCryptoServiceProvider r = new RNGCryptoServiceProvider()) r.GetBytes(b);
            return (BitConverter.ToUInt32(b, 0) % 1000000).ToString("D6");
        }

        public static bool IsLocal(IPAddress ip) {
            if (ip.IsIPv4MappedToIPv6) ip = ip.MapToIPv4();
            if (IPAddress.IsLoopback(ip)) return true;
            if (ip.AddressFamily != AddressFamily.InterNetwork) return false;
            byte[] a = ip.GetAddressBytes();
            return a[0] == 10 || (a[0] == 172 && a[1] >= 16 && a[1] <= 31) || (a[0] == 192 && a[1] == 168);
        }

        public static List<string> Addresses() {
            List<string> list = new List<string>();
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces()) {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (UnicastIPAddressInformation u in ni.GetIPProperties().UnicastAddresses)
                    if (u.Address.AddressFamily == AddressFamily.InterNetwork && IsLocal(u.Address) && !IPAddress.IsLoopback(u.Address)) list.Add(u.Address.ToString());
            }
            return list;
        }

        public static void Run(int port, bool test) {
            testMode = test;
            Native.SetProcessDPIAware();
            code = NewCode();
            TcpListener listener = new TcpListener(IPAddress.Any, port);
            listener.Start();
            Console.WriteLine();
            Console.WriteLine("  Digit PC ligado em " + Environment.MachineName + " (" + Pc.Width + "x" + Pc.Height + ")");
            Console.WriteLine();
            Console.WriteLine("  No celular: Digit > Configuracoes > Controlar o PC");
            foreach (string a in Addresses()) Console.WriteLine("    Endereco: " + a + ":" + port);
            Console.WriteLine("    Codigo:   " + code);
            Console.WriteLine();
            Console.WriteLine("  So funciona na mesma rede Wi-Fi. Cada celular precisa do codigo e do seu Sim aqui no PC.");
            Console.WriteLine("  Feche esta janela para desligar.");
            Console.WriteLine();
            while (true) {
                TcpClient client = listener.AcceptTcpClient();
                ThreadPool.QueueUserWorkItem(Handle, client);
            }
        }

        static void Handle(object state) {
            TcpClient client = (TcpClient)state;
            try {
                using (client) {
                    IPEndPoint remote = (IPEndPoint)client.Client.RemoteEndPoint;
                    if (!IsLocal(remote.Address)) return;
                    string ip = remote.Address.IsIPv4MappedToIPv6 ? remote.Address.MapToIPv4().ToString() : remote.Address.ToString();
                    client.ReceiveTimeout = 15000;
                    NetworkStream s = client.GetStream();
                    string head = ReadHead(s);
                    if (head == null) return;
                    string[] lines = head.Split(new[] { "\r\n" }, StringSplitOptions.None);
                    string[] first = lines[0].Split(' ');
                    if (first.Length < 2) return;
                    string method = first[0], target = first[1];
                    Dictionary<string, string> headers = new Dictionary<string, string>();
                    for (int i = 1; i < lines.Length; i++) { int c = lines[i].IndexOf(':'); if (c > 0) headers[lines[i].Substring(0, c).Trim().ToLowerInvariant()] = lines[i].Substring(c + 1).Trim(); }
                    int length = 0;
                    if (headers.ContainsKey("content-length")) int.TryParse(headers["content-length"], out length);
                    length = Math.Max(0, Math.Min(length, 64000));
                    byte[] body = new byte[length];
                    int read = 0;
                    while (read < length) { int n = s.Read(body, read, length - read); if (n <= 0) break; read += n; }
                    string path = target.Split('?')[0];
                    Dictionary<string, object> input = length > 0 ? SafeJson(Encoding.UTF8.GetString(body, 0, read)) : new Dictionary<string, object>();
                    string token = headers.ContainsKey("x-digit-token") ? headers["x-digit-token"] : "";
                    Route(s, method, path, input, token, ip);
                }
            } catch (Exception) { /* a dropped phone connection is normal */ }
        }

        static Dictionary<string, object> SafeJson(string text) {
            try { Dictionary<string, object> d = json.Deserialize<Dictionary<string, object>>(text); return d ?? new Dictionary<string, object>(); }
            catch (Exception) { return new Dictionary<string, object>(); }
        }

        static string Str(Dictionary<string, object> d, string k) { object v; return d.TryGetValue(k, out v) && v != null ? Convert.ToString(v, System.Globalization.CultureInfo.InvariantCulture) : ""; }
        static double Num(Dictionary<string, object> d, string k, double def) { double v; return double.TryParse(Str(d, k), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out v) ? v : def; }

        static void Route(NetworkStream s, string method, string path, Dictionary<string, object> input, string token, string ip) {
            if (method == "GET" && path == "/") { Send(s, 200, "text/plain; charset=utf-8", Encoding.UTF8.GetBytes("Digit PC: abra o app Digit no celular > Controlar o PC")); return; }
            if (method == "GET" && path == "/info") { Json(s, 200, new Dictionary<string, object> { { "app", "digit-pc" }, { "version", 1 }, { "name", Environment.MachineName } }); return; }
            if (method == "POST" && path == "/pair") { Pair(s, input, ip); return; }
            bool ok;
            lock (gate) { string owner; ok = token.Length > 0 && tokens.TryGetValue(token, out owner) && owner == ip; }
            if (!ok) { Json(s, 401, new Dictionary<string, object> { { "error", "pareie de novo" } }); return; }
            if (method == "GET" && path == "/frame.jpg") {
                byte[] jpg = Pc.Capture(1280, 55);
                if (jpg == null) { Send(s, 204, "text/plain", new byte[0]); return; }
                Send(s, 200, "image/jpeg", jpg, "X-Screen-Width: " + Pc.Width + "\r\nX-Screen-Height: " + Pc.Height + "\r\n");
                return;
            }
            if (method == "POST" && path == "/input") {
                string result = "ok";
                try {
                    string type = Str(input, "type");
                    if (type == "click") Pc.Click(Num(input, "x", 0.5), Num(input, "y", 0.5), Str(input, "button"), Str(input, "double") == "True" || Str(input, "double") == "true");
                    else if (type == "move") Pc.Move(Num(input, "x", 0.5), Num(input, "y", 0.5));
                    else if (type == "drag") Pc.Drag(Num(input, "x1", 0), Num(input, "y1", 0), Num(input, "x2", 0), Num(input, "y2", 0));
                    else if (type == "scroll") Pc.Scroll((int)Num(input, "dy", 0), Num(input, "x", -1), Num(input, "y", -1));
                    else if (type == "text") Pc.Type(Str(input, "text").Length > 4000 ? Str(input, "text").Substring(0, 4000) : Str(input, "text"));
                    else if (type == "key") Pc.Key(Str(input, "keys"));
                    else result = "comando desconhecido";
                } catch (Exception e) { result = "erro: " + e.Message; }
                Json(s, 200, new Dictionary<string, object> { { "result", result } });
                return;
            }
            if (method == "POST" && path == "/bye") {
                lock (gate) tokens.Remove(token);
                Console.WriteLine("  " + DateTime.Now.ToString("HH:mm") + " celular " + ip + " desconectou");
                Json(s, 200, new Dictionary<string, object> { { "ok", true } });
                return;
            }
            Send(s, 404, "text/plain", Encoding.UTF8.GetBytes("nao encontrado"));
        }

        static void Pair(NetworkStream s, Dictionary<string, object> input, string ip) {
            lock (gate) {
                DateTime until;
                if (locked.TryGetValue(ip, out until) && until > DateTime.Now) { Json(s, 200, new Dictionary<string, object> { { "state", "locked" } }); return; }
                if (Str(input, "code").Trim() != code) {
                    int n; wrong.TryGetValue(ip, out n); n++; wrong[ip] = n;
                    if (n >= 5) { locked[ip] = DateTime.Now.AddMinutes(10); wrong[ip] = 0; }
                    Json(s, 200, new Dictionary<string, object> { { "state", n >= 5 ? "locked" : "wrong_code" } });
                    return;
                }
                wrong[ip] = 0;
            }
            string device = Str(input, "device");
            if (device.Length > 60) device = device.Substring(0, 60);
            bool allow;
            // Test mode exists only for the automated check on this PC itself; a phone is never approved without a person.
            if (testMode && ip == "127.0.0.1") allow = true;
            else allow = MessageBox.Show(
                "O celular " + (device.Length > 0 ? device + " " : "") + "(" + ip + ") quer VER e CONTROLAR este computador pelo Digit.\n\nPermitir?",
                "Digit PC", MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2, MessageBoxOptions.DefaultDesktopOnly) == DialogResult.Yes;
            if (!allow) { Json(s, 200, new Dictionary<string, object> { { "state", "denied" } }); return; }
            string token = Random(24);
            lock (gate) tokens[token] = ip;
            Console.WriteLine("  " + DateTime.Now.ToString("HH:mm") + " celular " + ip + " conectado. Feche esta janela para cortar o acesso.");
            Json(s, 200, new Dictionary<string, object> { { "state", "approved" }, { "token", token }, { "name", Environment.MachineName }, { "width", Pc.Width }, { "height", Pc.Height } });
        }

        static string ReadHead(NetworkStream s) {
            StringBuilder sb = new StringBuilder();
            while (sb.Length < 16000) {
                int c = s.ReadByte();
                if (c < 0) return null;
                sb.Append((char)c);
                if (sb.Length >= 4 && sb[sb.Length - 1] == '\n' && sb[sb.Length - 2] == '\r' && sb[sb.Length - 3] == '\n' && sb[sb.Length - 4] == '\r') return sb.ToString(0, sb.Length - 4);
            }
            return null;
        }

        static void Json(NetworkStream s, int status, Dictionary<string, object> body) { Send(s, status, "application/json; charset=utf-8", Encoding.UTF8.GetBytes(json.Serialize(body))); }

        static void Send(NetworkStream s, int status, string type, byte[] body, string extra = "") {
            string reason = status == 200 ? "OK" : status == 204 ? "No Content" : status == 401 ? "Unauthorized" : "Not Found";
            byte[] head = Encoding.ASCII.GetBytes("HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.Length +
                "\r\nCache-Control: no-store\r\n" + extra + "Connection: close\r\n\r\n");
            s.Write(head, 0, head.Length);
            s.Write(body, 0, body.Length);
            s.Flush();
        }
    }
}
'@

Add-Type -TypeDefinition $source -ReferencedAssemblies System.Drawing, System.Windows.Forms, System.Web.Extensions
$Host.UI.RawUI.WindowTitle = "Digit PC - feche para desligar"
[DigitPc.Server]::Run($Port, [bool]$TestMode)
