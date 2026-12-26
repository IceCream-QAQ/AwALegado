using System;
using AwAUI.WebView;
using AwAUI.WebView.Desktop;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        WebViewRegistry.RegisterDefault(DesktopWebView.CreateBackend());
        new awalegado.Launcher().run(args);
    }
}
