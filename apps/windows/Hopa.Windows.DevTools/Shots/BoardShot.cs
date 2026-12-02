using System.IO;
using System.Text.Json.Nodes;
using System.Windows;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui;
using Hopa.Windows.Ui.Board;

namespace Hopa.Windows.DevTools.Shots;

/// <summary>
/// `--shot-board &lt;dir&gt;` (family W2.3, W2.4): the family board hub over made-up data, one PNG per
/// page, with the key page before and after a compared fingerprint. No sidecar, no real content.
/// </summary>
internal static class BoardShot
{
    public static async Task Run(string directory)
    {
        Directory.CreateDirectory(directory);
        var engine = new DemoBoardEngine();
        var window = new BoardWindow(engine) { Width = 900, Height = 640 };
        window.Show();
        foreach (var (key, _) in BoardViewModel.Pages)
        {
            await window.ShowPageAsync(key);
            await Task.Delay(250);
            WindowScreenshot.Save(window, Path.Combine(directory, $"board-{key}.png"));
        }

        var peer = window.Model.Rows.First(row => row.Buttons.Count > 0);
        await window.Model.ActAsync(peer, peer.Buttons[0]);
        await Task.Delay(250);
        WindowScreenshot.Save(window, Path.Combine(directory, "board-keys-held.png"));
        window.Close();
    }

    /// <summary>Pages shaped like the sidecar's <c>board.state</c>, with invented people and items.</summary>
    private sealed class DemoBoardEngine : IBoardEngine
    {
        private bool held;

        private static readonly List<BoardMember> Members = new()
        {
            new("m-1", "Dana", HoldsPrivate: true, HasAccount: true),
            new("m-2", "Avi", HoldsPrivate: true, HasAccount: true),
            new("m-3", "Noam", HoldsPrivate: false, HasAccount: true),
            new("m-4", "Lia", HoldsPrivate: false, HasAccount: false),
        };

        private const string Pickup = """{"id":"pickup","type":"event","title":"Kindergarten pickup","start":"2026-12-01T14:30:00.000Z","importance":"critical","status":"open","version":2,"scope":"shared","ownership":{"state":"assigned","ownerId":"m-1","confirmed":false}}""";
        private const string Swim = """{"id":"swim","type":"event","title":"Swimming lesson","start":"2026-12-01T15:30:00.000Z","status":"open","version":1,"scope":"shared","ownership":{"state":"assigned","ownerId":"m-2","confirmed":true}}""";
        private const string Milk = """{"id":"milk","type":"task","title":"Buy milk","status":"open","version":1,"scope":"shared","ownership":{"state":"none"}}""";
        private const string Gift = """{"id":"gift","type":"task","title":"Birthday present","status":"open","version":1,"scope":"private","ownership":{"state":"assigned","ownerId":"m-2","confirmed":true}}""";

        public Task<BoardPage> BoardStateAsync(string view, string? from = null)
        {
            var raw = view switch
            {
                "myDay" => $$"""{"items":[{{Pickup}},{{Swim}},{{Milk}}],"occurrences":[{"itemId":"pickup","scope":"shared","date":"2026-12-01","start":"2026-12-01T14:30:00.000Z"},{"itemId":"swim","scope":"shared","date":"2026-12-01","start":"2026-12-01T15:30:00.000Z"}]}""",
                "group" => $$"""{"items":[{{Pickup}},{{Swim}},{{Milk}},{{Gift}}]}""",
                "calendar" => $$"""{"from":"2026-12-01","items":[{{Pickup}},{{Swim}}],"occurrences":[{"itemId":"pickup","scope":"shared","date":"2026-12-01","start":"2026-12-01T14:30:00.000Z"},{"itemId":"swim","scope":"shared","date":"2026-12-01","start":"2026-12-01T15:30:00.000Z"},{"itemId":"swim","scope":"shared","date":"2026-12-08","start":"2026-12-08T15:30:00.000Z"}]}""",
                "shopping" => """{"lists":[{"scope":"shared","stores":[{"id":"supermarket","name":"Supermarket"},{"id":"pharmacy","name":"Pharmacy"}],"items":[{"id":"s-1","storeId":"supermarket","name":"Milk","qty":2,"note":"1 L","addedBy":"m-1","addedAt":"x"},{"id":"s-2","storeId":"pharmacy","name":"Sunscreen","addedBy":"m-3","addedAt":"x"},{"id":"s-3","storeId":"supermarket","name":"Bread","addedBy":"m-1","addedAt":"x","bought":{"by":"m-2","at":"y"}}]}]}""",
                "rules" => """{"rules":[{"scope":"shared","rules":[{"id":"r-1","title":"Pizza on Thursday night","trigger":{"kind":"weekly","weekday":4,"time":"18:00","leadMinutes":60},"actionTemplate":{"adapter":"pizza","payload":{}},"limits":{},"area":"food","enabled":true,"createdBy":"m-1"}]}]}""",
                "preferences" => """{"preferences":[{"scope":"shared","preferences":[{"id":"p-1","aboutMemberId":"m-3","text":"No nuts","reason":"allergy","strength":"hard"},{"id":"p-2","text":"Quiet mornings on Saturday","strength":"soft"}]}]}""",
                "activity" => """{"activity":[{"id":"a-2","at":"2026-12-01T13:00:00.000Z","actor":"m-1","what":"Assigned Kindergarten pickup to Dana","kind":"assign","itemId":"pickup","scope":"shared"},{"id":"a-1","at":"2026-12-01T12:00:00.000Z","actor":"m-3","what":"Added Buy milk","kind":"create","itemId":"milk","scope":"shared"}]}""",
                _ => "{}",
            };
            return Task.FromResult(new BoardPage(
                view, "m-1", "2026-12-01", "Asia/Jerusalem", new[] { "shared", "private" },
                UpdateRequired: false, Pending: view == "myDay" ? 1 : 0, Members, JsonNode.Parse(raw)!.AsObject()));
        }

        public Task<string> ProposeAsync(string scope, JsonObject op) => Task.FromResult("op-demo");

        public Task<BoardKeyStatus> BoardKeysAsync() => Task.FromResult(Keys());

        public Task<BoardKeyStatus> VerifyKeyAsync(string? deviceId, string fingerprint)
        {
            held = true;
            return Task.FromResult(Keys());
        }

        private BoardKeyStatus Keys() => held
            ? new BoardKeyStatus("held", 1, "3f2a 9c41 07be d5e0 61a8 4c2f 9e17 b305", Array.Empty<BoardPeer>(), Array.Empty<string>(), null)
            : new BoardKeyStatus(
                "verify_wrapper",
                null,
                "3f2a 9c41 07be d5e0 61a8 4c2f 9e17 b305",
                new[] { new BoardPeer("phone-1", "a81c 52d9 e004 7b3f 19c6 d27a 0f85 4e2b") },
                Array.Empty<string>(),
                null);
    }
}
