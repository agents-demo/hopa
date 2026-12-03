using System.IO;
using System.Windows;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Ui.Board;

namespace Hopa.Windows.Ui.Shell;

/// <summary>The family board in the window (W2): toasts by tag, and the board pages.</summary>
public partial class MainWindow : Window
{
    private BoardToasts? boardToasts;
    private BoardWindow? boardWindow;

    /// <summary>Opens the family board hub, or brings it forward.</summary>
    private void OpenBoard()
    {
        if (client == null)
        {
            Log("board: the engine is not connected yet");
            return;
        }

        if (boardWindow is { IsLoaded: true })
        {
            boardWindow.Activate();
            return;
        }

        boardWindow = new BoardWindow(client) { Owner = this };
        boardWindow.Closed += (_, _) => boardWindow = null;
        boardWindow.Show();
    }

    /// <summary>Wires the board's events once the engine is up. Toast and page reactions run on the UI thread.</summary>
    private void AttachBoard(EngineHostClient engine)
    {
        var surface = (IToastSurface?)WinRtToastSurface.TryCreate(
            Path.Combine(AppContext.BaseDirectory, "hopa.ico"),
            line => Log(line))
            ?? new BalloonToastSurface((title, body) => tray?.ShowBalloon(title, body, record: false));
        boardToasts = new BoardToasts(
            surface,
            (key, action) => action == "snooze" ? engine.SnoozeAlertAsync(key) : engine.AnswerAlertAsync(key, action),
            line => Dispatcher.BeginInvoke(() => Log(line)));
        Log(boardToasts.CanRemove ? "board: Windows toasts by tag" : "board: balloon toasts (no removal)");
        engine.AlertShown += alert => Dispatcher.BeginInvoke(() => boardToasts.Show(alert));
        engine.AlertCancelled += key => Dispatcher.BeginInvoke(() => boardToasts.Cancel(key));
        engine.BoardDropped += (opId, code) => Dispatcher.BeginInvoke(() =>
        {
            Log($"board: a change was not kept ({code})");
            _ = boardWindow?.RefreshAsync();
        });
        engine.BoardChanged += (_, _) => Dispatcher.BeginInvoke(() => _ = boardWindow?.RefreshAsync());
    }
}
