# Ideas: features and UI/UX improvements

Candidates only; none is committed to. Written for the earlier forwarding connector, so read "replay" and "target system" in that light; the web screens and replies to approvers are now part of the design. Size: **S** = days, **M** = about a week or two, **L** = longer.

## Suggested next
1. **Tell the approver when an approval fails** (M). Today they see nothing and assume it worked.
2. **Alerts for operators** (S). Notify when messages reach `DEAD_LETTER` or polling stops.
3. **Operator console** (L). Replaces calling the admin endpoints by hand.

## Approver experience
| Idea | What changes for them | Size |
|---|---|---|
| Result reply mail | "Approved", or why not and what to do | M |
| Clearer pre-filled mail | The `mailto:` body says where to type remarks | S (sending system) |
| Reminder for pending approvals | A nudge after a set time; needs data from the source system | L |
| Localised replies | Replies in the approver's language | S, after replies exist |

## Operator console (React + TypeScript)
- **Queue:** counts per state; filter by state, system, sender, document number and date. Errors first.
- **Detail:** timeline from the audit history, parsed fields beside the subject, and the reason in plain language with a suggested action.
- **Safe replay:** show what will be sent and ask to confirm. For "outcome unknown", require ticking that the target system was checked.
- **Bulk replay** after an API outage, with a preview of the affected messages.
- **Rule tester:** paste a subject and body, see which rule matches and what would be sent, without sending.
- **Status banner:** last successful poll, API reachability, backlog age.
- **Accessibility:** state shown as text and icon, not colour alone; keyboard navigation.

The console needs first: user sign-in with roles (viewer, operator), the operator's name in the audit history, and search and paging in the admin API. Today there is one shared token.

## Reliability and operations
| Idea | Why | Size |
|---|---|---|
| Metrics (Prometheus) and dashboard | See volume, failure rate and time to complete | S |
| Gmail push notifications | Faster than polling | M |
| Data retention job | Purge or mask old remarks and addresses | S |
| Startup validation of rules and headers | Fail once at startup instead of on every mail | S |
| Back off failing label updates; recreate deleted labels | Labelling recovers without a restart | S |
| Detect redelivered copies by Message-ID | Extra duplicate protection | S |
| Several instances (rolling deploys) | Needs a lease re-check before each send and a test of two workers | M |
| CI pipeline | Run tests and build the image on every push | S |

## Features
| Idea | Size |
|---|---|
| Microsoft Graph or IMAP mail source | M each |
| Per-system API endpoint and credentials | M |
| Dry-run mode: parse and record, send nothing (useful for cut-over) | S |
| Attachments forwarded with an approval | M |
| Approval links opening a signed web page, as an alternative to `mailto:` | L |

## Deliberately out of scope
A visual mapping designer or workflow engine, and a message broker. Revisit only if configuration files stop being enough.
