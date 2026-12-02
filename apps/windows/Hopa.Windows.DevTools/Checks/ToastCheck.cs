using System.IO;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Shell;
using Windows.UI.Notifications;

namespace Hopa.Windows.DevTools.Checks;

/// <summary>
/// `--toast-check &lt;dir&gt;` (family W2.2): one board toast through the real Windows surface, shown by
/// its tag and removed by the same tag. Proves it twice: Windows' own notification history (the tag
/// is there, then gone) and a screenshot of the toast corner each time. Writes `toast-check.txt`.
/// The toast carries test text only.
/// </summary>
internal static class ToastCheck
{
    public static async Task Run(string directory)
    {
        Directory.CreateDirectory(directory);
        var lines = new List<string>();
        var surface = WinRtToastSurface.TryCreate(Path.Combine(AppContext.BaseDirectory, "hopa.ico"), lines.Add);
        if (surface == null)
        {
            lines.Add("toast surface: unavailable (the balloon fallback would be used)");
            await File.WriteAllLinesAsync(Path.Combine(directory, "toast-check.txt"), lines);
            return;
        }

        var toasts = new BoardToasts(surface, (_, _) => Task.CompletedTask, lines.Add);
        var alert = new BoardAlert(
            "toast-check:2026-11-29.confirm:a1",
            "HOPA toast check",
            "Shown by --toast-check, removed by its key",
            "toast-check",
            "shared",
            Urgent: false,
            new[] { "confirm", "snooze" });
        var tag = BoardToasts.TagFor(alert.Key);

        toasts.Show(alert);
        await Task.Delay(TimeSpan.FromSeconds(3));
        var shown = InHistory(tag);
        Capture(Path.Combine(directory, "toast-shown.png"));

        toasts.Cancel(alert.Key);
        await Task.Delay(TimeSpan.FromSeconds(2));
        var removed = !InHistory(tag);
        Capture(Path.Combine(directory, "toast-removed.png"));

        lines.Add($"toast surface: Windows toasts (app id {WinRtToastSurface.Aumid})");
        lines.Add($"shown by tag {tag}: {(shown ? "ok" : "FAIL")}");
        lines.Add($"removed by the same tag: {(removed ? "ok" : "FAIL")}");
        await File.WriteAllLinesAsync(Path.Combine(directory, "toast-check.txt"), lines);
    }

    private static bool InHistory(string tag) =>
        ToastNotificationManager.History.GetHistory(WinRtToastSurface.Aumid)
            .Any(toast => toast.Tag == tag && toast.Group == BoardToasts.Group);

    /// <summary>The bottom-right corner of the primary screen, where Windows shows a toast.</summary>
    private static void Capture(string path)
    {
        var screen = System.Windows.Forms.Screen.PrimaryScreen!.WorkingArea;
        var width = Math.Min(560, screen.Width);
        var height = Math.Min(260, screen.Height);
        using var bitmap = new System.Drawing.Bitmap(width, height);
        using (var graphics = System.Drawing.Graphics.FromImage(bitmap))
        {
            graphics.CopyFromScreen(screen.Right - width, screen.Bottom - height, 0, 0, bitmap.Size);
        }

        bitmap.Save(path, System.Drawing.Imaging.ImageFormat.Png);
    }
}
