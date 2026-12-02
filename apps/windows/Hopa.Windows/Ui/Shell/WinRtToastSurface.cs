using System.IO;
using System.Runtime.InteropServices;
using Microsoft.Win32;
using Windows.UI.Notifications;

namespace Hopa.Windows.Ui.Shell;

/// <summary>
/// Real Windows toasts through the Windows SDK projection (WD4): tagged, grouped, removable from
/// the notification center by tag. An unpackaged app needs an app id (AUMID): the installer puts it
/// on the Start-menu shortcut, and the app also registers it for the current user, so a run from
/// the build folder gets real toasts too. When none of that works the window falls back to the
/// balloon.
/// </summary>
internal sealed class WinRtToastSurface : IToastSurface
{
    public const string Aumid = "HOPA.Windows";

    private readonly ToastNotifier notifier;

    private WinRtToastSurface(ToastNotifier notifier)
    {
        this.notifier = notifier;
    }

    public bool CanRemove => true;

    /// <summary>The surface, or null when this Windows cannot show toasts for HOPA.</summary>
    public static WinRtToastSurface? TryCreate(string iconPath, Action<string> log)
    {
        var step = "register";
        try
        {
            Register(iconPath);
            step = "app id";
            SetCurrentProcessExplicitAppUserModelID(Aumid);
            step = "notifier";
            var notifier = ToastNotificationManager.CreateToastNotifier(Aumid);
            step = "setting";
            if (Setting(notifier) != NotificationSetting.Enabled)
            {
                log($"board: Windows toasts are turned off for HOPA ({notifier.Setting}); using the balloon");
                return null;
            }

            return new WinRtToastSurface(notifier);
        }
        catch (Exception error)
        {
            log($"board: Windows toasts are unavailable at {step} ({error.GetType().Name} 0x{error.HResult:X8}); using the balloon");
            return null;
        }
    }

    /// <summary>
    /// The first read right after the app id is registered can fail while Windows picks the
    /// registration up; one short retry covers that first run.
    /// </summary>
    private static NotificationSetting Setting(ToastNotifier notifier)
    {
        try
        {
            return notifier.Setting;
        }
        catch (COMException)
        {
            Thread.Sleep(500);
            return notifier.Setting;
        }
    }

    public void Show(string tag, string group, string title, string body, string xml, Action<string> activated)
    {
        var document = new global::Windows.Data.Xml.Dom.XmlDocument();
        document.LoadXml(xml);
        var toast = new ToastNotification(document)
        {
            Tag = tag,
            Group = group,
        };
        toast.Activated += (_, args) =>
        {
            if (args is ToastActivatedEventArgs activatedArgs)
            {
                activated(activatedArgs.Arguments);
            }
        };
        notifier.Show(toast);
    }

    public void Remove(string tag, string group) => ToastNotificationManager.History.Remove(tag, group, Aumid);

    /// <summary>The per-user app id registration Windows reads for an unpackaged app's toasts.</summary>
    private static void Register(string iconPath)
    {
        using var key = Registry.CurrentUser.CreateSubKey($@"Software\Classes\AppUserModelId\{Aumid}");
        key.SetValue("DisplayName", "HOPA");
        if (File.Exists(iconPath))
        {
            key.SetValue("IconUri", iconPath);
        }
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
    private static extern void SetCurrentProcessExplicitAppUserModelID(string appId);
}
