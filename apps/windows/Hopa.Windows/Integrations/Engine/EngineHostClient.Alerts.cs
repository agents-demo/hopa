using System.Text.Json.Nodes;

namespace Hopa.Windows.Integrations.Engine;

/// <summary>
/// The board's alerts (W1.6): the sidecar plans them and says which toast to show or remove by
/// key; a toast's button comes back here. `snooze` stays on this PC; `confirm`, `claim` and
/// `done` become board ops in the sidecar (C2).
/// </summary>
public sealed partial class EngineHostClient
{
    /// <summary>Show one toast tagged by its key (WD4).</summary>
    public event Action<BoardAlert>? AlertShown;

    /// <summary>Remove the toast tagged by this key (answered here or on another device).</summary>
    public event Action<string>? AlertCancelled;

    /// <summary>A toast button. Returns the op id when the answer became a board op.</summary>
    public async Task<string?> AnswerAlertAsync(string key, string action)
    {
        var response = Board(await RequestAsync(
            "alert.answer",
            new JsonObject { ["key"] = key, ["action"] = action },
            BoardWait));
        return response["opId"]?.GetValue<string>();
    }

    public async Task SnoozeAlertAsync(string key) =>
        Board(await RequestAsync("alert.snooze", new JsonObject { ["key"] = key }, BoardWait));
}
