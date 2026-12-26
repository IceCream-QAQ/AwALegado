using System;
using AwAUI.WebView;
using AwAUI.WebView.MacOS;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        if (OperatingSystem.IsMacOS()) WebViewRegistry.RegisterDefault(new MacWebViewBackend());
        new awalegado.Launcher().run(args);
    }
}
