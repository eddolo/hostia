using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Text;
using System.Threading;
using System.Windows.Forms;

class Hostia {
    static readonly string Folder = AppDomain.CurrentDomain.BaseDirectory;
    static ProcessStartInfo Program(string name) {
        var path = Path.Combine(Folder, name);
        if (!File.Exists(path)) throw new FileNotFoundException("Missing " + name + ". Run Hostia Setup again.");
        return new ProcessStartInfo(path) { WorkingDirectory = Folder, UseShellExecute = false, CreateNoWindow = true };
    }
    static bool Running(string path) {
        foreach (var p in Process.GetProcessesByName(Path.GetFileNameWithoutExtension(path))) using(p) {
            try {
                if (p.SessionId == Process.GetCurrentProcess().SessionId &&
                    String.Equals(p.MainModule.FileName, path, StringComparison.OrdinalIgnoreCase)) return true;
            } catch (InvalidOperationException) {} catch (System.ComponentModel.Win32Exception) {}
        }
        return false;
    }
    static bool Unlock(Process hub) {
        using(var form = new Form {Text="Unlock Hostia", ClientSize=new Size(428,177),
                StartPosition=FormStartPosition.CenterScreen, FormBorderStyle=FormBorderStyle.FixedDialog,
                MaximizeBox=false, MinimizeBox=false, Font=new Font("Segoe UI",10),
                Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath)}) {
            var input = new TextBox {UseSystemPasswordChar=true, MaxLength=512, Bounds=new Rectangle(18,66,390,30)};
            var open = new Button {Text="Unlock", DialogResult=DialogResult.OK, Bounds=new Rectangle(305,117,104,37)};
            var cancel = new Button {Text="Cancel", DialogResult=DialogResult.Cancel, Bounds=new Rectangle(195,117,100,37)};
            form.Controls.AddRange(new Control[]{input, open, cancel, new Label {Text="Enter the storage passphrase for this hub.\nYour account password is separate.",Bounds=new Rectangle(16,12,396,50)}});
            form.AcceptButton=open; form.CancelButton=cancel;
            if (form.ShowDialog()!=DialogResult.OK) return false;
            byte[] bytes=Encoding.UTF8.GetBytes(input.Text+"\n");
            input.Clear();
            try {
                var pipe=hub.StandardInput.BaseStream;
                pipe.Write(bytes,0,bytes.Length);pipe.Flush();
            } finally { Array.Clear(bytes,0,bytes.Length); }
            return true;
        }
    }
    static bool StartHub(ProcessStartInfo info) {
        info.Arguments="--desktop";
        info.RedirectStandardInput=true;
        info.RedirectStandardOutput=true;
        using(var hub=Process.Start(info)) {
            try {
                string line;
                bool locked=false;
                while ((line=hub.StandardOutput.ReadLine())!=null) {
                    if (line=="HOSTIA_UNLOCK") {
                        locked=true;
                        if (!Unlock(hub)) return false;
                    }
                    if (line=="HOSTIA_READY") return true;
                }
                throw new Exception(locked ? "Unable to unlock the hub. Check your storage passphrase and try again." :
                    "The hub could not start. Check for another running copy of Hostia and check access to the data folder. For diagnostics run Start Hostia.cmd in the installation folder.");
            } finally {hub.StandardInput.Close();}
        }
    }
    [STAThread] static void Main() {
        try {
            Application.EnableVisualStyles();
            bool first;
            using(var gate=new Mutex(true,@"Local\HostiaDesktopStartup",out first)) {
                if (!first) return;
                var hub=Program("hostia-hub.exe");
                var ui=Program("hostia-desktop.exe");
                if (!Running(hub.FileName)&&!StartHub(hub)) return;
                using(Process.Start(ui)) {}
            }
        } catch(Exception e) { MessageBox.Show(e.Message,"Hostia",MessageBoxButtons.OK,MessageBoxIcon.Error); }
    }
}
