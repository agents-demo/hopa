namespace Hopa.Windows.Integrations.Engine;

/// <summary>
/// A sync pass changed one conversation on this PC (a turn, a title or a
/// tombstone arrived from a peer). Only the id travels; message text never does.
/// </summary>
public sealed class ChatChangedEventArgs : EventArgs
{
    public ChatChangedEventArgs(string conversationId)
    {
        ConversationId = conversationId;
    }

    /// <summary>The thread the engine changed; the window reloads the row it shows.</summary>
    public string ConversationId { get; }
}
