using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Board;
using Xunit;

namespace Hopa.Windows.Tests;

/// <summary>Family W2.3/W2.4: every board page and the key page, over a fake engine with the sidecar's shapes.</summary>
public sealed class BoardViewModelTests
{
    /// <summary>Pages as the sidecar's <c>board.state</c> builds them, and the proposals it receives.</summary>
    internal sealed class FakeBoard : IBoardEngine
    {
        public List<(string Scope, JsonObject Op)> Proposed { get; } = new();

        public string? Refuse { get; set; }

        public bool UpdateRequired { get; set; }

        public int Pending { get; set; }

        public BoardKeyStatus Keys { get; set; } = new("verify_wrapper", null, "aaaa bbbb", new[] { new BoardPeer("phone-1", "1111 2222") }, new[] { "tablet-1" }, null);

        public Task<BoardPage> BoardStateAsync(string view, string? from = null)
        {
            if (Refuse == "not_ready")
            {
                throw new BoardRefusedException("not_ready", "not yet");
            }

            var raw = JsonNode.Parse(Pages.For(view))!.AsObject();
            var members = new List<BoardMember>
            {
                new("m-1", "Dana", HoldsPrivate: true, HasAccount: true),
                new("m-2", "Noam", HoldsPrivate: false, HasAccount: true),
                new("m-3", "Lia", HoldsPrivate: false, HasAccount: false),
            };
            return Task.FromResult(new BoardPage(view, "m-1", "2026-12-01", "Asia/Jerusalem", new[] { "shared", "private" }, UpdateRequired, Pending, members, raw));
        }

        public Task<string> ProposeAsync(string scope, JsonObject op)
        {
            if (Refuse is { } code)
            {
                return Task.FromException<string>(new BoardRefusedException(code, "SECRET message"));
            }

            Proposed.Add((scope, op));
            return Task.FromResult($"op-{Proposed.Count}");
        }

        public Task<BoardKeyStatus> BoardKeysAsync() => Task.FromResult(Keys);

        public Task<BoardKeyStatus> VerifyKeyAsync(string? deviceId, string fingerprint)
        {
            if (fingerprint != "1111 2222")
            {
                return Task.FromException<BoardKeyStatus>(new BoardRefusedException("unknown_fingerprint", "no"));
            }

            Keys = new BoardKeyStatus("held", 1, "aaaa bbbb", Array.Empty<BoardPeer>(), Array.Empty<string>(), null);
            return Task.FromResult(Keys);
        }
    }

    internal static class Pages
    {
        private const string Pickup = """{"id":"pickup","type":"event","title":"Kindergarten pickup","start":"2026-12-01T14:30:00.000Z","importance":"critical","status":"open","version":2,"scope":"shared","ownership":{"state":"assigned","ownerId":"m-1","confirmed":false}}""";
        private const string Milk = """{"id":"milk","type":"task","title":"Buy milk","status":"open","version":1,"scope":"shared","ownership":{"state":"none"}}""";
        private const string Gift = """{"id":"gift","type":"task","title":"Surprise gift","status":"open","version":1,"scope":"private","ownership":{"state":"assigned","ownerId":"m-2","confirmed":true}}""";

        public static string For(string view) => view switch
        {
            "myDay" => $$"""{"items":[{{Pickup}},{{Milk}}],"occurrences":[{"itemId":"pickup","scope":"shared","date":"2026-12-01","start":"2026-12-01T14:30:00.000Z"}]}""",
            "group" => $$"""{"items":[{{Pickup}},{{Milk}},{{Gift}}]}""",
            "calendar" => $$"""{"from":"2026-12-01","items":[{{Pickup}}],"occurrences":[{"itemId":"pickup","scope":"shared","date":"2026-12-01","start":"2026-12-01T14:30:00.000Z"},{"itemId":"pickup","scope":"shared","date":"2026-12-08","start":"2026-12-08T14:30:00.000Z"}]}""",
            "shopping" => """{"lists":[{"scope":"shared","stores":[{"id":"supermarket","name":"Supermarket"}],"items":[{"id":"s-1","storeId":"supermarket","name":"Milk","qty":2,"note":"1 L","addedBy":"m-1","addedAt":"x"},{"id":"s-2","storeId":"supermarket","name":"Bread","addedBy":"m-1","addedAt":"x","bought":{"by":"m-2","at":"y"}}]}]}""",
            "rules" => """{"rules":[{"scope":"shared","rules":[{"id":"r-1","title":"Pizza on Thursday","trigger":{"kind":"weekly","weekday":4,"time":"18:00","leadMinutes":60},"actionTemplate":{"adapter":"pizza","payload":{}},"limits":{},"area":"food","enabled":true,"createdBy":"m-1"}]}]}""",
            "preferences" => """{"preferences":[{"scope":"shared","preferences":[{"id":"p-1","aboutMemberId":"m-2","text":"No nuts","reason":"allergy","strength":"hard"},{"id":"p-2","text":"Quiet mornings","strength":"soft"}]}]}""",
            "activity" => """{"activity":[{"id":"a-2","at":"2026-12-01T13:00:00.000Z","actor":"m-1","what":"Assigned Kindergarten pickup","kind":"assign","itemId":"pickup","scope":"shared"},{"id":"a-1","at":"2026-12-01T12:00:00.000Z","actor":"m-2","what":"Added Buy milk","kind":"create","itemId":"milk","scope":"shared","undone":{"at":"z","by":"m-1"}}]}""",
            _ => "{}",
        };
    }

    [Fact]
    public async Task MyDayShowsTodaysTimesAndTheAnswersTheBoardOffers()
    {
        var model = new BoardViewModel(new FakeBoard());
        await model.LoadAsync("myDay");

        Assert.Equal("My day", model.Title);
        Assert.Equal(2, model.Rows.Count);
        var pickup = model.Rows[0];
        Assert.Equal("Kindergarten pickup", pickup.Title);
        Assert.Equal("16:30 today", pickup.Detail); // 14:30 UTC in Jerusalem
        Assert.Equal("Important", pickup.Badge);
        Assert.Equal(new[] { "confirm", "done" }, pickup.Buttons.Select(button => button.Kind));
        Assert.Equal(new[] { "claim" }, model.Rows[1].Buttons.Select(button => button.Kind));
        Assert.True(model.CanAdd);
    }

    [Fact]
    public async Task FamilyNamesHoldersAsParentsAndShowsEveryItem()
    {
        var model = new BoardViewModel(new FakeBoard());
        await model.LoadAsync("group");

        Assert.Equal("Family", model.Title);
        Assert.Equal(new[] { "Parent", "Child", "Child" }, model.Rows.Take(3).Select(row => row.Badge));
        Assert.Equal("No account yet", model.Rows[2].Detail);
        var gift = model.Rows.Single(row => row.ItemId == "gift");
        Assert.Equal("Parents only", gift.Badge);
        Assert.Equal("Noam is on it", gift.Detail);
        Assert.Equal("private", gift.Scope);
    }

    [Fact]
    public async Task CalendarListsEachOccurrenceWithItsDay()
    {
        var model = new BoardViewModel(new FakeBoard());
        await model.LoadAsync("calendar");

        Assert.Equal(new[] { "Tue 1 Dec 16:30", "Tue 8 Dec 16:30" }, model.Rows.Select(row => row.Detail));
        Assert.False(model.CanAdd);
    }

    [Fact]
    public async Task ShoppingRulesPreferencesAndActivityReadTheirParts()
    {
        var model = new BoardViewModel(new FakeBoard());

        await model.LoadAsync("shopping");
        Assert.Equal(new[] { "Milk × 2", "Bread" }, model.Rows.Select(row => row.Title));
        Assert.Equal("Supermarket · 1 L", model.Rows[0].Detail);
        Assert.Equal("Bought", model.Rows[1].Badge);

        await model.LoadAsync("rules");
        var rule = Assert.Single(model.Rows);
        Assert.Equal(("Pizza on Thursday", "Thu 18:00"), (rule.Title, rule.Detail));

        await model.LoadAsync("preferences");
        Assert.Equal(new[] { "Must", "Prefer" }, model.Rows.Select(row => row.Badge));
        Assert.Equal("Noam · allergy", model.Rows[0].Detail);

        await model.LoadAsync("activity");
        Assert.Equal("Dana · 15:00", model.Rows[0].Detail);
        Assert.Equal("Undone", model.Rows[1].Badge);
    }

    [Fact]
    public async Task AddingProposesATaskOrAShoppingItemWithoutIds()
    {
        var board = new FakeBoard();
        var model = new BoardViewModel(board);
        await model.LoadAsync("myDay");
        Assert.True(await model.AddAsync("  Call the plumber "));
        await model.LoadAsync("shopping");
        Assert.True(await model.AddAsync("Eggs"));
        Assert.False(await model.AddAsync("   "));

        var (scope, task) = board.Proposed[0];
        Assert.Equal("shared", scope);
        Assert.Equal("create", task["kind"]!.GetValue<string>());
        Assert.Equal("Call the plumber", task["item"]!["title"]!.GetValue<string>());
        Assert.Null(task["item"]!["id"]);
        Assert.Null(task["opId"]);
        var shopping = board.Proposed[1].Op;
        Assert.Equal(("shopping", "item.add", "Eggs"), (shopping["ns"]!.GetValue<string>(), shopping["kind"]!.GetValue<string>(), shopping["name"]!.GetValue<string>()));
        Assert.Null(shopping["id"]);
    }

    [Fact]
    public async Task AnAnswerProposesTheOpAndARefusalShowsOnlyTheCodesSentence()
    {
        var board = new FakeBoard();
        var model = new BoardViewModel(board);
        await model.LoadAsync("myDay");
        var pickup = model.Rows[0];

        Assert.True(await model.ActAsync(pickup, pickup.Buttons[0]));
        var op = board.Proposed.Single().Op;
        Assert.Equal(("confirm", "pickup", 2), (op["kind"]!.GetValue<string>(), op["itemId"]!.GetValue<string>(), op["version"]!.GetValue<int>()));

        board.Refuse = "stale";
        Assert.False(await model.ActAsync(pickup, pickup.Buttons[1]));
        Assert.Equal(BoardViewModel.Explain("stale"), model.Status);
        Assert.DoesNotContain("SECRET", model.Status);
    }

    [Fact]
    public async Task TheBannerSaysUpdateRequiredPendingOrNotReady()
    {
        var board = new FakeBoard { Pending = 2 };
        var model = new BoardViewModel(board);
        await model.LoadAsync("group");
        Assert.Equal("2 changes waiting to reach the other devices.", model.Banner);
        Assert.True(model.HasBanner);

        board.UpdateRequired = true;
        await model.ReloadAsync();
        Assert.StartsWith("Some of the board needs a newer HOPA", model.Banner);

        board.Refuse = "not_ready";
        await model.ReloadAsync();
        Assert.Empty(model.Rows);
        Assert.Equal(BoardViewModel.Explain("not_ready"), model.Banner);
    }

    [Fact]
    public async Task TheKeyPageComparesAFingerprintAndThenHoldsTheKey()
    {
        var model = new BoardViewModel(new FakeBoard());
        await model.LoadAsync("keys");

        Assert.Equal("Parents' key", model.Title);
        Assert.Equal("aaaa bbbb", model.Rows[1].Detail);
        var peer = model.Rows.Single(row => row.Buttons.Any());
        Assert.Equal(("1111 2222", "phone-1"), (peer.Fingerprint, peer.DeviceId));
        Assert.Contains(model.Rows, row => row.DeviceId == "tablet-1" && row.Badge == "Waiting");

        Assert.True(await model.ActAsync(peer, peer.Buttons[0]));
        Assert.StartsWith("This PC holds the parents' key", model.Rows[0].Title);
        Assert.Equal("This PC now holds the parents' key.", model.Status);

        Assert.False(await model.ActAsync(peer with { Fingerprint = "9999" }, peer.Buttons[0]));
        Assert.Equal(BoardViewModel.Explain("unknown_fingerprint"), model.Status);
    }

    [Fact]
    public void FamilyWordsStayOnTheScreen()
    {
        Assert.Equal("Parent", BoardRows.RoleLabel(new BoardMember("m", "A", HoldsPrivate: true, HasAccount: true)));
        Assert.Equal("Child", BoardRows.RoleLabel(new BoardMember("m", "B", HoldsPrivate: false, HasAccount: true)));
    }
}
