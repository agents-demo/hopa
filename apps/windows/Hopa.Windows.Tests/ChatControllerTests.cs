using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Panes;
using Hopa.Windows.Host;
using Xunit;

namespace Hopa.Windows.Tests;

/// <summary>The turn lifecycle is testable without the sidecar process or a window.</summary>
public sealed class ChatControllerTests
{
    [Fact]
    public async Task ASendAddsBothBubblesAndUpdatesTheConversation()
    {
        var engine = new FakeEngine
        {
            Turn = new TurnResult("Opened Notepad.", "c1", "Notepad", new JsonArray(), true),
        };
        var chat = new ChatViewModel();
        var conversations = new ConversationsViewModel();
        var controller = new ChatController(engine, chat, conversations);
        var changed = 0;
        controller.MessagesChanged += () => changed++;

        var report = await controller.SendAsync("open notepad", attachment: null);

        Assert.Null(report.Error);
        Assert.Equal("Opened Notepad.", report.Answer);
        Assert.Equal("Notepad", report.Title);
        Assert.Equal("c1", controller.CurrentId);
        Assert.Equal(2, chat.Messages.Count);
        Assert.Single(conversations.All);
        Assert.Equal(2, changed);
        Assert.False(controller.Running);
    }

    [Fact]
    public async Task AFailedTurnIsAnErrorReportAndTheRunningFlagClears()
    {
        var engine = new FakeEngine { Failure = new InvalidOperationException("sidecar is gone") };
        var chat = new ChatViewModel();
        var controller = new ChatController(engine, chat, new ConversationsViewModel());

        var report = await controller.SendAsync("hello", attachment: null);

        Assert.Equal("sidecar is gone", report.Error);
        Assert.True(chat.ErrorVisible);
        Assert.False(controller.Running);
    }

    [Fact]
    public async Task SelectKeepsTheComposerDraftPerConversation()
    {
        var engine = new FakeEngine
        {
            Open = id => id == "a"
                ? new JsonObject
                {
                    ["title"] = "First",
                    ["messages"] = new JsonArray(new JsonObject { ["role"] = "user", ["text"] = "one" }),
                }
                : new JsonObject { ["title"] = "Second", ["messages"] = new JsonArray() },
        };
        var chat = new ChatViewModel();
        var controller = new ChatController(engine, chat, new ConversationsViewModel());

        Assert.Equal("First", await controller.SelectAsync("a"));
        chat.ComposerText = "draft";
        Assert.Equal("Second", await controller.SelectAsync("b"));
        Assert.Equal("", chat.ComposerText);
        Assert.Equal("First", await controller.SelectAsync("a"));
        Assert.Equal("draft", chat.ComposerText);
    }

    [Fact]
    public async Task ReloadRereadsTheConversationTheEngineChangedElsewhere()
    {
        var version = 1;
        var engine = new FakeEngine
        {
            Open = id => new JsonObject
            {
                ["title"] = $"T{version}",
                ["messages"] = new JsonArray(new JsonObject { ["role"] = "user", ["text"] = $"v{version}" }),
            },
        };
        var chat = new ChatViewModel();
        var controller = new ChatController(engine, chat, new ConversationsViewModel());

        Assert.Equal("T1", await controller.SelectAsync("a"));
        Assert.Null(await controller.SelectAsync("a"));

        version = 2;
        Assert.Equal("T2", await controller.ReloadAsync("a"));
        Assert.Equal("a", controller.CurrentId);
        Assert.Equal("v2", chat.Messages.Single().Text);
    }

    [Fact]
    public async Task ReloadYieldsToASelectionMadeWhileItWasInFlight()
    {
        var engine = new FakeEngine
        {
            Open = id => new JsonObject
            {
                ["title"] = id.ToUpperInvariant(),
                ["messages"] = new JsonArray(),
            },
        };
        var chat = new ChatViewModel();
        var controller = new ChatController(engine, chat, new ConversationsViewModel());
        Assert.Equal("A", await controller.SelectAsync("a"));

        var gate = new TaskCompletionSource<JsonObject?>(TaskCreationOptions.RunContinuationsAsynchronously);
        engine.OpenGates["a"] = gate;
        var reload = controller.ReloadAsync("a");

        // The person selects b while the reload of a still waits for its reply.
        Assert.Equal("B", await controller.SelectAsync("b"));
        gate.SetResult(new JsonObject { ["title"] = "STALE", ["messages"] = new JsonArray() });

        Assert.Null(await reload);
        Assert.Equal("b", controller.CurrentId);
    }

    [Fact]
    public async Task ReloadYieldsToATurnThatStartedWhileItWasInFlight()
    {
        var engine = new FakeEngine
        {
            Open = id => new JsonObject { ["title"] = "A", ["messages"] = new JsonArray() },
        };
        var chat = new ChatViewModel();
        var controller = new ChatController(engine, chat, new ConversationsViewModel());
        Assert.Equal("A", await controller.SelectAsync("a"));

        var turnGate = new TaskCompletionSource<TurnResult>(TaskCreationOptions.RunContinuationsAsynchronously);
        engine.TurnGate = turnGate;
        var turn = controller.SendAsync("hello", null);
        Assert.True(controller.Running);

        var openGate = new TaskCompletionSource<JsonObject?>(TaskCreationOptions.RunContinuationsAsynchronously);
        engine.OpenGates["a"] = openGate;
        var reload = controller.ReloadAsync("a");
        openGate.SetResult(new JsonObject { ["title"] = "STALE", ["messages"] = new JsonArray() });

        Assert.Null(await reload);
        Assert.Contains(chat.Messages, message => message.Text == "hello");

        turnGate.SetResult(new TurnResult("answer", "a", "A", null, true));
        Assert.Equal("answer", (await turn).Answer);
    }

    [Fact]
    public async Task CreateAddsTheRowTheEngineReturned()
    {
        var engine = new FakeEngine
        {
            Created = new JsonObject { ["id"] = "c2", ["title"] = "New chat" },
        };
        var conversations = new ConversationsViewModel();
        var controller = new ChatController(engine, new ChatViewModel(), conversations);

        var row = await controller.CreateAsync();

        Assert.NotNull(row);
        Assert.Equal("c2", row!.Id);
        Assert.Single(conversations.All);
        Assert.Single(conversations.Visible);
    }

    [Fact]
    public async Task LoadCreatesTheFirstConversationOnlyWhenAsked()
    {
        var engine = new FakeEngine
        {
            Created = new JsonObject { ["id"] = "c1", ["title"] = "First" },
        };
        var conversations = new ConversationsViewModel();
        var controller = new ChatController(engine, new ChatViewModel(), conversations);

        var first = await controller.LoadAsync(includeArchived: false, createIfEmpty: true);
        Assert.Equal("c1", first);
        Assert.Single(conversations.All);

        var empty = new ConversationsViewModel();
        var second = new ChatController(
            new FakeEngine { Created = null },
            new ChatViewModel(),
            empty);
        Assert.Null(await second.LoadAsync(includeArchived: true, createIfEmpty: false));
        Assert.Empty(empty.All);
    }

    [Fact]
    public async Task LoadReplacesTheListItWasGiven()
    {
        var engine = new FakeEngine
        {
            Conversations = new List<JsonObject>
            {
                new() { ["id"] = "a", ["title"] = "A", ["updatedAt"] = 10L },
                new() { ["id"] = "b", ["title"] = "B", ["updatedAt"] = 20L },
            },
        };
        var conversations = new ConversationsViewModel();
        var controller = new ChatController(engine, new ChatViewModel(), conversations);

        var first = await controller.LoadAsync(includeArchived: false, createIfEmpty: false);

        Assert.Equal("b", first);
        Assert.Equal(2, conversations.All.Count);
        Assert.Equal("b", conversations.Visible[0].Id);
    }

    private sealed class FakeEngine : IChatEngine
    {
        public TurnResult Turn { get; set; } =
            new("answer", "c1", "Title", null, true);

        public Exception? Failure { get; set; }

        public JsonObject? Created { get; set; }

        public List<JsonObject> Conversations { get; set; } = new();

        public Func<string, JsonObject?> Open { get; set; } = _ => new JsonObject();

        /// <summary>An open for this id waits until the test completes its gate.</summary>
        public Dictionary<string, TaskCompletionSource<JsonObject?>> OpenGates { get; } = new();

        /// <summary>A turn waits until the test completes its gate.</summary>
        public TaskCompletionSource<TurnResult>? TurnGate { get; set; }

        public Task<TurnResult> StartTurnAsync(
            string goal,
            string? conversationId,
            JsonObject? attachment = null,
            bool planApproved = false,
            IReadOnlyList<string>? checkpoints = null,
            bool paused = false) =>
            Failure != null
                ? Task.FromException<TurnResult>(Failure)
                : TurnGate?.Task ?? Task.FromResult(Turn);

        public Task<JsonObject?> OpenConversationAsync(string id) =>
            OpenGates.TryGetValue(id, out var gate) ? gate.Task : Task.FromResult(Open(id));

        public Task<JsonObject?> CreateConversationAsync() =>
            Task.FromResult(Created);

        public Task<List<JsonObject>> ListConversationsAsync(bool includeArchived = false) =>
            Task.FromResult(Conversations);
    }
}
