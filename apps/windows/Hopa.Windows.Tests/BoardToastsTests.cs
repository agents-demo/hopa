using System.Xml.Linq;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Shell;
using Xunit;

namespace Hopa.Windows.Tests;

/// <summary>Family W2.2: toasts tagged by the alert key, removed by it, answered through the sidecar.</summary>
[Collection("notification history")]
public sealed class BoardToastsTests
{
    private sealed class FakeSurface : IToastSurface
    {
        public FakeSurface(bool canRemove) => CanRemove = canRemove;

        public bool CanRemove { get; }

        public List<(string Tag, string Group, string Xml, Action<string> Activated)> Shown { get; } = new();

        public List<(string Tag, string Group)> Removed { get; } = new();

        public void Show(string tag, string group, string title, string body, string xml, Action<string> activated) =>
            Shown.Add((tag, group, xml, activated));

        public void Remove(string tag, string group) => Removed.Add((tag, group));
    }

    private static BoardAlert Alert(string key = "item-1:2026-11-29.confirm:a1", string title = "Pickup <&> \"soon\"") =>
        new(key, title, "Are you on it?", "item-1", "shared", Urgent: true, new[] { "confirm", "done", "snooze", "dance" });

    [Fact]
    public void AShortKeyIsItsOwnTagAndALongOneHashesStably()
    {
        Assert.Equal("item-1:2026-11-29.confirm:a1", BoardToasts.TagFor("item-1:2026-11-29.confirm:a1"));
        var longKey = new string('x', 80) + ":2026-11-29.heads-up:a1";
        var tag = BoardToasts.TagFor(longKey);
        Assert.True(tag.Length <= BoardToasts.MaxTag);
        Assert.StartsWith("h-", tag);
        Assert.Equal(tag, BoardToasts.TagFor(longKey));
        Assert.NotEqual(tag, BoardToasts.TagFor(longKey + "2"));
    }

    [Fact]
    public void ShowTagsTheToastAndCancelRemovesItByTheSameTag()
    {
        var surface = new FakeSurface(canRemove: true);
        var toasts = new BoardToasts(surface, (_, _) => Task.CompletedTask, _ => { });

        toasts.Show(Alert());
        toasts.Cancel("item-1:2026-11-29.confirm:a1");

        var shown = Assert.Single(surface.Shown);
        Assert.Equal(("item-1:2026-11-29.confirm:a1", BoardToasts.Group), (shown.Tag, shown.Group));
        Assert.Equal(new[] { ("item-1:2026-11-29.confirm:a1", BoardToasts.Group) }, surface.Removed);
    }

    [Fact]
    public void TheXmlEscapesContentAndOffersOnlyKnownActions()
    {
        var xml = XDocument.Parse(ToastXml.Build(Alert()));
        var texts = xml.Descendants("text").Select(text => text.Value).ToList();
        Assert.Equal(new[] { "Pickup <&> \"soon\"", "Are you on it?" }, texts);
        Assert.Equal("reminder", xml.Root!.Attribute("scenario")!.Value);
        var actions = xml.Descendants("action").ToList();
        Assert.Equal(new[] { "I'm on it", "Done", "Later" }, actions.Select(action => action.Attribute("content")!.Value));
        var (key, action) = ToastXml.Parse(actions[0].Attribute("arguments")!.Value);
        Assert.Equal(("item-1:2026-11-29.confirm:a1", "confirm"), (key, action));
    }

    [Fact]
    public async Task AButtonAnswersThroughTheSidecarAndARefusalLogsOnlyItsCode()
    {
        var surface = new FakeSurface(canRemove: true);
        var answers = new List<(string, string)>();
        var logs = new List<string>();
        var refuse = false;
        var toasts = new BoardToasts(
            surface,
            (key, action) =>
            {
                answers.Add((key, action));
                return refuse ? Task.FromException(new BoardRefusedException("stale", "SECRET text")) : Task.CompletedTask;
            },
            logs.Add);
        toasts.Show(Alert());

        surface.Shown[0].Activated(ToastXml.Arguments("item-1:2026-11-29.confirm:a1", "confirm"));
        refuse = true;
        surface.Shown[0].Activated(ToastXml.Arguments("item-1:2026-11-29.confirm:a1", "done"));
        surface.Shown[0].Activated("nonsense");
        await Task.Delay(50);

        Assert.Equal(new[] { ("item-1:2026-11-29.confirm:a1", "confirm"), ("item-1:2026-11-29.confirm:a1", "done") }, answers);
        var line = Assert.Single(logs);
        Assert.Contains("stale", line);
        Assert.DoesNotContain("SECRET", line);
    }

    [Fact]
    public void TheBalloonFallbackCannotRemoveAndSaysSoOnce()
    {
        var surface = new FakeSurface(canRemove: false);
        var logs = new List<string>();
        var toasts = new BoardToasts(surface, (_, _) => Task.CompletedTask, logs.Add);

        toasts.Show(Alert());
        toasts.Cancel("item-1:2026-11-29.confirm:a1");
        toasts.Cancel("item-1:2026-11-29.confirm:a2");

        Assert.False(toasts.CanRemove);
        Assert.Empty(surface.Removed);
        Assert.Single(logs);
    }

    [Fact]
    public void TheHistoryRecordsAReminderWithoutItsText()
    {
        NotificationHistory.Clear();
        var toasts = new BoardToasts(new FakeSurface(canRemove: true), (_, _) => Task.CompletedTask, _ => { });

        toasts.Show(Alert(title: "SECRET pickup"));

        var entry = Assert.Single(NotificationHistory.Recent());
        Assert.Equal("Urgent reminder", entry.Title);
        Assert.Equal("", entry.Text);
        NotificationHistory.Clear();
    }
}
