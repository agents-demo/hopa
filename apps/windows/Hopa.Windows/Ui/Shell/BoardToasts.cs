using System.Security.Cryptography;
using System.Text;
using Hopa.Windows.Integrations.Engine;

namespace Hopa.Windows.Ui.Shell;

/// <summary>Where toasts go: real Windows toasts with a tag, or the tray balloon.</summary>
public interface IToastSurface
{
    /// <summary>False for the balloon: it cannot be taken back once shown.</summary>
    bool CanRemove { get; }

    /// <summary>Shows <paramref name="xml"/> tagged <paramref name="tag"/>; a button press calls <paramref name="activated"/>.</summary>
    void Show(string tag, string group, string title, string body, string xml, Action<string> activated);

    void Remove(string tag, string group);
}

/// <summary>
/// The board's toasts on this PC (family W2.2, WD4). The sidecar says which alert to show and
/// which to take back by its stable key; a toast is tagged by that key, so an alert answered on
/// another device disappears here too. A button answers through the sidecar: `snooze` stays on
/// this PC, the others become board ops (C2). Without a toast surface that can remove (a dev run
/// with no AUMID), the balloon is used and removal is logged as unavailable.
///
/// Title and body are board content: shown, never logged; the notification history records that a
/// reminder was shown, not its text.
/// </summary>
public sealed class BoardToasts
{
    public const string Group = "hopa.board";

    /// <summary>Windows keeps at most 64 characters of a toast tag.</summary>
    public const int MaxTag = 64;

    private readonly IToastSurface surface;
    private readonly Func<string, string, Task> answer;
    private readonly Action<string> log;
    private bool warnedRemoval;

    public BoardToasts(IToastSurface surface, Func<string, string, Task> answer, Action<string> log)
    {
        this.surface = surface;
        this.answer = answer;
        this.log = log;
    }

    public bool CanRemove => surface.CanRemove;

    /// <summary>The toast tag of an alert key: the key itself, or a stable hash when it is too long.</summary>
    public static string TagFor(string key)
    {
        if (key.Length <= MaxTag)
        {
            return key;
        }

        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(key));
        return "h-" + Convert.ToHexString(hash)[..40].ToLowerInvariant();
    }

    public void Show(BoardAlert alert)
    {
        surface.Show(TagFor(alert.Key), Group, alert.Title, alert.Body, ToastXml.Build(alert), OnActivated);
        NotificationHistory.Record(alert.Urgent ? "Urgent reminder" : "Reminder", "");
    }

    public void Cancel(string key)
    {
        if (!surface.CanRemove)
        {
            if (!warnedRemoval)
            {
                warnedRemoval = true;
                log("board: toasts cannot be removed in this run (no app id); balloons stay until they fade");
            }

            return;
        }

        surface.Remove(TagFor(key), Group);
    }

    /// <summary>A toast button: its arguments name the alert key and the action.</summary>
    public void OnActivated(string arguments)
    {
        var (key, action) = ToastXml.Parse(arguments);
        if (key.Length == 0 || action.Length == 0)
        {
            return;
        }

        _ = AnswerAsync(key, action);
    }

    private async Task AnswerAsync(string key, string action)
    {
        try
        {
            await answer(key, action);
        }
        catch (Exception error)
        {
            // The code is the board's (stale, update_required...); never the toast text.
            var code = error is BoardRefusedException refused ? refused.Code : error.GetType().Name;
            log($"board: the toast answer {action} was refused ({code})");
        }
    }
}

/// <summary>The toast XML and its button arguments.</summary>
public static class ToastXml
{
    private static readonly Dictionary<string, string> Labels = new()
    {
        ["confirm"] = "I'm on it",
        ["claim"] = "I'll take it",
        ["done"] = "Done",
        ["snooze"] = "Later",
    };

    public static string Arguments(string key, string action) =>
        $"action={Uri.EscapeDataString(action)}&key={Uri.EscapeDataString(key)}";

    public static (string Key, string Action) Parse(string arguments)
    {
        var key = "";
        var action = "";
        foreach (var part in arguments.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var pair = part.Split('=', 2);
            if (pair.Length != 2)
            {
                continue;
            }

            var value = Uri.UnescapeDataString(pair[1]);
            if (pair[0] == "key")
            {
                key = value;
            }
            else if (pair[0] == "action")
            {
                action = value;
            }
        }

        return (key, action);
    }

    public static string Build(BoardAlert alert)
    {
        var builder = new StringBuilder();
        builder.Append("<toast launch=\"").Append(Escape(Arguments(alert.Key, "open"))).Append('"');
        if (alert.Urgent)
        {
            builder.Append(" scenario=\"reminder\"");
        }

        builder.Append("><visual><binding template=\"ToastGeneric\">");
        builder.Append("<text>").Append(Escape(alert.Title)).Append("</text>");
        builder.Append("<text>").Append(Escape(alert.Body)).Append("</text>");
        builder.Append("</binding></visual>");
        var actions = alert.Actions.Where(Labels.ContainsKey).ToList();
        if (actions.Count > 0)
        {
            builder.Append("<actions>");
            foreach (var action in actions)
            {
                builder.Append("<action content=\"").Append(Escape(Labels[action]))
                    .Append("\" arguments=\"").Append(Escape(Arguments(alert.Key, action)))
                    .Append("\" activationType=\"foreground\"/>");
            }

            builder.Append("</actions>");
        }

        builder.Append("</toast>");
        return builder.ToString();
    }

    private static string Escape(string text) => System.Security.SecurityElement.Escape(text) ?? "";
}

/// <summary>The tray balloon as a toast surface: shows, cannot remove.</summary>
internal sealed class BalloonToastSurface : IToastSurface
{
    private readonly Action<string, string> balloon;

    public BalloonToastSurface(Action<string, string> balloon)
    {
        this.balloon = balloon;
    }

    public bool CanRemove => false;

    public void Show(string tag, string group, string title, string body, string xml, Action<string> activated) =>
        balloon(title, body);

    public void Remove(string tag, string group)
    {
    }
}
