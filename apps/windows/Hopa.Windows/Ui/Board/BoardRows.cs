using System.Globalization;
using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;

namespace Hopa.Windows.Ui.Board;

/// <summary>A button on a row: its label, and the op kind or command it sends.</summary>
public sealed record BoardAction(string Label, string Kind);

/// <summary>One line of a board page, whatever the page: a title, a detail line, a badge, its buttons.</summary>
public sealed record BoardRow(
    string Title,
    string Detail = "",
    string Badge = "",
    string ItemId = "",
    string Scope = "shared",
    int Version = 0,
    IReadOnlyList<BoardAction>? Actions = null,
    string Fingerprint = "",
    string? DeviceId = null)
{
    public IReadOnlyList<BoardAction> Buttons => Actions ?? Array.Empty<BoardAction>();

    /// <summary>The detail is a key code people compare by eye: shown large and monospaced.</summary>
    public bool IsCode => Fingerprint.Length > 0;
}

/// <summary>
/// Turns the sidecar's page view models into rows. Pure and decision-free (WD1): it labels and
/// formats what the sidecar computed. This is a screen, so it is the one place family words appear:
/// a holder of <c>board.private</c> is shown as a parent, everyone else as a child (D17, D18).
/// </summary>
public static class BoardRows
{
    public const string Parent = "Parent";
    public const string Child = "Child";

    public static string RoleLabel(BoardMember member) => member.HoldsPrivate ? Parent : Child;

    public static IReadOnlyList<BoardRow> For(BoardPage page) => page.Page switch
    {
        "myDay" => MyDay(page),
        "group" => Group(page),
        "calendar" => Calendar(page),
        "shopping" => Shopping(page),
        "rules" => Rules(page),
        "preferences" => Preferences(page),
        "activity" => Activity(page),
        _ => Array.Empty<BoardRow>(),
    };

    public static IReadOnlyList<BoardRow> MyDay(BoardPage page)
    {
        var rows = new List<BoardRow>();
        var items = Items(page);
        foreach (var occurrence in page.Array("occurrences"))
        {
            var item = items.GetValueOrDefault(Text(occurrence, "itemId"));
            rows.Add(ItemRow(page, item, $"{Time(page, Text(occurrence, "start"))} today", occurrence));
        }

        foreach (var item in page.Array("items"))
        {
            if (rows.All(row => row.ItemId != Text(item, "id")))
            {
                rows.Add(ItemRow(page, item, Owner(page, item), null));
            }
        }

        return rows;
    }

    public static IReadOnlyList<BoardRow> Group(BoardPage page)
    {
        var rows = page.Members
            .Select(member => new BoardRow(
                member.Name,
                member.HasAccount ? "" : "No account yet",
                RoleLabel(member)))
            .ToList();
        rows.AddRange(page.Array("items").Select(item => ItemRow(page, item, Owner(page, item), null)));
        return rows;
    }

    public static IReadOnlyList<BoardRow> Calendar(BoardPage page)
    {
        var items = Items(page);
        return page.Array("occurrences")
            .Select(occurrence =>
            {
                var item = items.GetValueOrDefault(Text(occurrence, "itemId"));
                var day = DateTime.TryParse(Text(occurrence, "date"), CultureInfo.InvariantCulture, DateTimeStyles.None, out var date)
                    ? date.ToString("ddd d MMM", CultureInfo.InvariantCulture)
                    : Text(occurrence, "date");
                return ItemRow(page, item, $"{day} {Time(page, Text(occurrence, "start"))}", occurrence);
            })
            .ToList();
    }

    public static IReadOnlyList<BoardRow> Shopping(BoardPage page)
    {
        var rows = new List<BoardRow>();
        foreach (var list in page.Array("lists"))
        {
            var scope = Text(list, "scope");
            var stores = (list["stores"] as JsonArray)?.OfType<JsonObject>().ToList() ?? new List<JsonObject>();
            var names = stores.ToDictionary(store => Text(store, "id"), store => Text(store, "name"));
            foreach (var item in (list["items"] as JsonArray)?.OfType<JsonObject>() ?? Enumerable.Empty<JsonObject>())
            {
                var qty = item["qty"]?.GetValue<int>() ?? 1;
                var note = Text(item, "note");
                rows.Add(new BoardRow(
                    qty > 1 ? $"{Text(item, "name")} × {qty}" : Text(item, "name"),
                    string.Join(" · ", new[] { names.GetValueOrDefault(Text(item, "storeId"), Text(item, "storeId")), note }.Where(text => text.Length > 0)),
                    item["bought"] != null ? "Bought" : ScopeBadge(scope),
                    Text(item, "id"),
                    scope));
            }
        }

        return rows;
    }

    public static IReadOnlyList<BoardRow> Rules(BoardPage page) =>
        page.Array("rules")
            .SelectMany(list => (list["rules"] as JsonArray)?.OfType<JsonObject>().Select(rule => (Text(list, "scope"), rule))
                ?? Enumerable.Empty<(string, JsonObject)>())
            .Select(pair =>
            {
                var (scope, rule) = pair;
                var trigger = rule["trigger"] as JsonObject;
                var when = trigger == null ? "" : $"{Weekday(trigger["weekday"]?.GetValue<int>() ?? 0)} {Text(trigger, "time")}";
                return new BoardRow(
                    Text(rule, "title"),
                    when,
                    rule["enabled"]?.GetValue<bool>() == false ? "Off" : ScopeBadge(scope),
                    Text(rule, "id"),
                    scope);
            })
            .ToList();

    public static IReadOnlyList<BoardRow> Preferences(BoardPage page) =>
        page.Array("preferences")
            .SelectMany(list => (list["preferences"] as JsonArray)?.OfType<JsonObject>().Select(preference => (Text(list, "scope"), preference))
                ?? Enumerable.Empty<(string, JsonObject)>())
            .Select(pair =>
            {
                var (scope, preference) = pair;
                var about = Name(page, Text(preference, "aboutMemberId"));
                return new BoardRow(
                    Text(preference, "text"),
                    string.Join(" · ", new[] { about, Text(preference, "reason") }.Where(text => text.Length > 0)),
                    Text(preference, "strength") == "hard" ? "Must" : "Prefer",
                    Text(preference, "id"),
                    scope);
            })
            .ToList();

    public static IReadOnlyList<BoardRow> Activity(BoardPage page) =>
        page.Array("activity")
            .Select(entry => new BoardRow(
                Text(entry, "what"),
                $"{Name(page, Text(entry, "actor"))} · {Time(page, Text(entry, "at"))}",
                entry["undone"] != null ? "Undone" : ScopeBadge(Text(entry, "scope")),
                Text(entry, "itemId"),
                Text(entry, "scope")))
            .ToList();

    /// <summary>The key page: this PC's fingerprint, then each peer to compare (W2.4).</summary>
    public static IReadOnlyList<BoardRow> Keys(BoardKeyStatus status)
    {
        var state = status.State switch
        {
            "held" => $"This PC holds the parents' key (version {status.Epoch}).",
            "not_holder" => "Only parents hold this key.",
            "waiting_secrets" => "Loading the keys this PC keeps…",
            "verify_wrapper" => "A device offered the key. Compare its code before this PC accepts it.",
            "waiting_wrap" => "Waiting for a parent's device to share the key with this PC.",
            "unavailable" => "The board could not reach the key service. It will try again.",
            _ => status.State,
        };
        var rows = new List<BoardRow>
        {
            new(state, status.LostEpoch is { } lost ? $"Private items from key version {lost} can no longer be read." : ""),
            new("This PC's code (show it on the other device)", status.OwnFingerprint, Fingerprint: status.OwnFingerprint),
        };
        rows.AddRange(status.ToVerify.Select(peer => new BoardRow(
            "Code of the device offering the key: check it matches what that device shows",
            peer.Fingerprint,
            "Check",
            Actions: new[] { new BoardAction("The codes match", "verify") },
            Fingerprint: peer.Fingerprint,
            DeviceId: peer.DeviceId)));
        rows.AddRange(status.UnverifiedTargets.Select(device => new BoardRow(
            "A parent's device is waiting",
            "Compare codes with it once to share the key",
            "Waiting",
            DeviceId: device)));
        return rows;
    }

    private static BoardRow ItemRow(BoardPage page, JsonObject? item, string detail, JsonObject? occurrence)
    {
        if (item == null)
        {
            // The sidecar sends every item a page refers to; this is only a guard.
            return new BoardRow("Item", detail);
        }

        var scope = Text(item, "scope");
        return new BoardRow(
            Text(item, "title"),
            detail,
            Badge(item, scope),
            Text(item, "id"),
            scope.Length > 0 ? scope : Text(occurrence ?? new JsonObject(), "scope"),
            item["version"]?.GetValue<int>() ?? 0,
            Actions(page, item));
    }

    /// <summary>The answers the board offers on an item. The sidecar's reducer has the last word.</summary>
    private static IReadOnlyList<BoardAction> Actions(BoardPage page, JsonObject item)
    {
        var status = Text(item, "status");
        if (status is "done" or "cancelled")
        {
            return Array.Empty<BoardAction>();
        }

        var ownership = item["ownership"] as JsonObject;
        var state = ownership == null ? "none" : Text(ownership, "state");
        var mine = ownership != null && Text(ownership, "ownerId") == page.MemberId;
        var actions = new List<BoardAction>();
        if (state is "none" or "open")
        {
            actions.Add(new BoardAction("I'll take it", "claim"));
        }
        else if (mine && ownership?["confirmed"]?.GetValue<bool>() != true)
        {
            actions.Add(new BoardAction("I'm on it", "confirm"));
        }

        if (mine && item["recurrence"] == null)
        {
            actions.Add(new BoardAction("Done", "done"));
        }

        return actions;
    }

    private static string Badge(JsonObject item, string scope)
    {
        var status = Text(item, "status");
        if (status is "done" or "cancelled")
        {
            return status == "done" ? "Done" : "Cancelled";
        }

        if (Text(item, "importance") == "critical")
        {
            return "Important";
        }

        return ScopeBadge(scope);
    }

    private static string ScopeBadge(string scope) => scope == "private" ? "Parents only" : "";

    private static string Owner(BoardPage page, JsonObject item)
    {
        var ownership = item["ownership"] as JsonObject;
        return ownership == null ? "" : Text(ownership, "state") switch
        {
            "assigned" => Name(page, Text(ownership, "ownerId")) + (ownership["confirmed"]?.GetValue<bool>() == true ? " is on it" : " (not confirmed)"),
            "open" => "Who can take it?",
            _ => "Nobody yet",
        };
    }

    private static Dictionary<string, JsonObject> Items(BoardPage page)
    {
        var items = new Dictionary<string, JsonObject>();
        foreach (var item in page.Array("items"))
        {
            items.TryAdd(Text(item, "id"), item);
        }

        return items;
    }

    private static string Name(BoardPage page, string memberId) =>
        page.Members.FirstOrDefault(member => member.Id == memberId)?.Name ?? (memberId.Length > 0 ? "Someone" : "");

    /// <summary>An instant as the group's local time, HH:mm.</summary>
    public static string Time(BoardPage page, string iso)
    {
        if (!DateTimeOffset.TryParse(iso, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var instant))
        {
            return "";
        }

        try
        {
            var zone = TimeZoneInfo.FindSystemTimeZoneById(page.Timezone);
            return TimeZoneInfo.ConvertTime(instant, zone).ToString("HH:mm", CultureInfo.InvariantCulture);
        }
        catch (Exception)
        {
            return instant.ToLocalTime().ToString("HH:mm", CultureInfo.InvariantCulture);
        }
    }

    private static string Weekday(int day) =>
        ((DayOfWeek)(((day % 7) + 7) % 7)).ToString()[..3];

    private static string Text(JsonObject node, string key) => node[key] is JsonValue value && value.TryGetValue<string>(out var text) ? text : "";
}
