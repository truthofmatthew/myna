import EventKit
import Foundation
import UserNotifications

/// The things the AI can do on the Mac during a call, as ElevenLabs client tools (docs/PROTOCOL.md, "AI agent on a
/// call"). Each tool is defined on the agent in ElevenLabs with the same name and parameters.
enum AgentActions {
    private static let store = EKEventStore()

    /// Runs one tool call and hands back the text the agent hears as its result. `caller` names who's on the line.
    static func run(_ name: String, _ p: [String: Any], caller: String, note: @escaping (String) -> Void,
                    reply: @escaping (String, Bool) -> Void) {
        switch name {
        case "add_calendar_event":
            addEvent(p, caller: caller, note: note, reply: reply)
        case "take_message":
            let message = p["message"] as? String ?? ""
            let callback = (p["callback_number"] as? String).map { " Call back on \($0)." } ?? ""
            note("Message: \(message)\(callback)")
            notify("Message from \(caller)", message + callback)
            reply("Saved. Matthew will see it.", false)
        default:
            reply("Myna doesn't know the tool \(name).", true)
        }
    }

    /// Asks for calendar access ahead of time, so the prompt doesn't wait for an answer in the middle of a call.
    static func askForCalendar() {
        if EKEventStore.authorizationStatus(for: .event) == .notDetermined { store.requestWriteOnlyAccessToEvents { _, _ in } }
    }

    /// A calendar event with an alert at its start, for "remind Matthew to call back at 5".
    private static func addEvent(_ p: [String: Any], caller: String, note: @escaping (String) -> Void,
                                 reply: @escaping (String, Bool) -> Void) {
        guard let title = p["title"] as? String, let when = p["start"] as? String,
              let start = ISO8601DateFormatter().date(from: when) else {
            return reply("Need a title and a start time as ISO 8601 with a UTC offset, like 2026-12-18T17:00:00+03:30.", true)
        }
        // Write-only access is enough to add events, and asks for less than full access.
        store.requestWriteOnlyAccessToEvents { allowed, _ in
            guard allowed, let calendar = store.defaultCalendarForNewEvents else {
                return reply("Myna isn't allowed to add to the calendar on this Mac.", true)
            }
            let event = EKEvent(eventStore: store)
            event.calendar = calendar
            event.title = title
            event.startDate = start
            event.endDate = start.addingTimeInterval(Double(p["minutes"] as? Int ?? 15) * 60)
            event.notes = [p["notes"] as? String, "From a call with \(caller), added by Myna's AI."].compactMap { $0 }.joined(separator: "\n")
            event.addAlarm(EKAlarm(relativeOffset: 0))
            do {
                try store.save(event, span: .thisEvent)
                note("Added to calendar: \(title), \(start.formatted(date: .abbreviated, time: .shortened))")
                reply("Added to Matthew's calendar.", false)
            } catch {
                reply("The calendar refused it: \(error.localizedDescription)", true)
            }
        }
    }

    private static func notify(_ title: String, _ body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }
}
