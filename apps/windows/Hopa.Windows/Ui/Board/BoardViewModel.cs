using System.Collections.ObjectModel;
using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Panes;

namespace Hopa.Windows.Ui.Board;

/// <summary>
/// The family board window (W2.3, W2.4): one page at a time, read with <c>board.state</c>, written
/// with <c>board.propose</c>. Every refusal shows the board's stable code as a sentence; a change
/// event reloads the page. No decision is made here (WD1).
/// </summary>
public sealed class BoardViewModel : ObservableObject
{
    public static readonly IReadOnlyList<(string Key, string Label)> Pages = new[]
    {
        ("myDay", "My day"),
        ("group", "Family"),
        ("calendar", "Calendar"),
        ("shopping", "Shopping"),
        ("rules", "Rules"),
        ("preferences", "Preferences"),
        ("activity", "Activity"),
        ("keys", "Parents' key"),
    };

    private readonly IBoardEngine engine;
    private string current = "myDay";
    private string banner = "";
    private string status = "";
    private BoardPage? page;

    public BoardViewModel(IBoardEngine engine)
    {
        this.engine = engine;
    }

    public ObservableCollection<BoardRow> Rows { get; } = new();

    public string Current
    {
        get => current;
        private set
        {
            if (Set(ref current, value))
            {
                Raise(nameof(Title));
                Raise(nameof(CanAdd));
                Raise(nameof(AddHint));
            }
        }
    }

    public string Title => Pages.FirstOrDefault(entry => entry.Key == Current).Label ?? Current;

    /// <summary>Update required, not ready, or changes waiting to sync; empty when all is well.</summary>
    public string Banner
    {
        get => banner;
        private set
        {
            if (Set(ref banner, value))
            {
                Raise(nameof(HasBanner));
            }
        }
    }

    public bool HasBanner => Banner.Length > 0;

    /// <summary>The outcome of the last action, as a sentence.</summary>
    public string Status
    {
        get => status;
        private set => Set(ref status, value);
    }

    public bool CanAdd => Current is "myDay" or "group" or "shopping";

    public string AddHint => Current == "shopping" ? "Add to the shopping list" : "Add a task for the family";

    public BoardPage? Page => page;

    public async Task LoadAsync(string view)
    {
        Current = view;
        try
        {
            if (view == "keys")
            {
                var keys = await engine.BoardKeysAsync();
                Replace(BoardRows.Keys(keys));
                Banner = "";
                return;
            }

            page = await engine.BoardStateAsync(view);
            Replace(BoardRows.For(page));
            Banner = page.UpdateRequired
                ? "Some of the board needs a newer HOPA. Update to see and change everything."
                : page.Pending > 0
                    ? $"{page.Pending} change{(page.Pending == 1 ? "" : "s")} waiting to reach the other devices."
                    : "";
        }
        catch (BoardRefusedException refused)
        {
            Replace(Array.Empty<BoardRow>());
            Banner = Explain(refused.Code);
        }
    }

    public Task ReloadAsync() => LoadAsync(Current);

    /// <summary>Adds a task (My day, Family) or a shopping item. Returns true when the board took it.</summary>
    public async Task<bool> AddAsync(string text)
    {
        var title = text.Trim();
        if (title.Length == 0 || !CanAdd)
        {
            return false;
        }

        var op = Current == "shopping"
            ? new JsonObject
            {
                ["v"] = 2,
                ["ns"] = "shopping",
                ["nsv"] = 1,
                ["kind"] = "item.add",
                ["storeId"] = "supermarket",
                ["name"] = title,
            }
            : new JsonObject
            {
                ["v"] = 1,
                ["kind"] = "create",
                ["item"] = new JsonObject { ["type"] = "task", ["title"] = title },
            };
        return await ProposeAsync("shared", op);
    }

    /// <summary>A row's button: an op on the item, or a fingerprint the person compared (W2.4).</summary>
    public async Task<bool> ActAsync(BoardRow row, BoardAction action)
    {
        if (action.Kind == "verify")
        {
            try
            {
                var keys = await engine.VerifyKeyAsync(row.DeviceId, row.Fingerprint);
                Replace(BoardRows.Keys(keys));
                Status = keys.State == "held" ? "This PC now holds the parents' key." : "Thanks. The key arrives with the next sync.";
                return true;
            }
            catch (BoardRefusedException refused)
            {
                Status = Explain(refused.Code);
                return false;
            }
        }

        return await ProposeAsync(row.Scope, new JsonObject
        {
            ["v"] = 1,
            ["kind"] = action.Kind,
            ["itemId"] = row.ItemId,
            ["version"] = row.Version,
        });
    }

    private async Task<bool> ProposeAsync(string scope, JsonObject op)
    {
        try
        {
            await engine.ProposeAsync(scope, op);
            Status = "Saved. It reaches the other devices when they sync.";
            await ReloadAsync();
            return true;
        }
        catch (BoardRefusedException refused)
        {
            Status = Explain(refused.Code);
            return false;
        }
    }

    /// <summary>The board's stable codes as sentences for this screen; the message text is never shown.</summary>
    public static string Explain(string code) => code switch
    {
        "stale" => "Someone changed this first. Here is the board as it is now.",
        "forbidden" => "Only a parent can do that.",
        "not_found" => "That is no longer on the board.",
        "conflict" => "That clashes with the board as it is now.",
        "invalid" => "The board could not take that change.",
        "not_ready" => "The family board starts once this PC is paired with the family.",
        "update_required" => "This needs a newer HOPA.",
        "scope_not_held" => "This PC does not hold the parents' key yet.",
        "unknown_fingerprint" => "That code was not offered to this PC. Ask the other device to share the key again.",
        "E_SCOPE" => "This PC may not change that part of the board.",
        "E_RATE" => "Too many changes at once. Try again in a moment.",
        _ => $"The board refused that ({code}).",
    };

    private void Replace(IEnumerable<BoardRow> rows)
    {
        Rows.Clear();
        foreach (var row in rows)
        {
            Rows.Add(row);
        }
    }
}
