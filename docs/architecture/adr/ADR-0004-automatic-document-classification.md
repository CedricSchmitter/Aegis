# ADR-0004: Automatic document classification and readable filenames

Status: accepted (implemented for issue #23; application policy relaxed for issue #183 on 2026-12-12). Date:
2026-09-18.

## Context

Issue #23 asks that new uploads are organized automatically once they are durably stored and archived with OCR,
and that both members can follow, correct, accept or reject the results and restart failed processing. It also
asks for deterministic, human-readable download and export names. The building blocks exist: the bounded AI
execution boundary of [ADR-0003](ADR-0003-bounded-ai-execution.md) (durable runs, budgets, retries, cancellation,
source-version check, effect ledger) and the vocabulary, provenance and review states of
[ADR-0002](ADR-0002-document-tree-and-labels.md). Issue #59 found that a reused idempotency key could return a run
for different work; this had to be fixed before automatic jobs were connected. Model selection per workload is
tracked separately (#64); all workloads use Sonnet 5.

## Decision

### States and ownership

Storage, archival/OCR and AI processing are three separate visible states:

| State | Owner | Values |
|---|---|---|
| Capture | Documents (`documents`) | saved once the original is in ingress and the record committed |
| Archival/OCR | Documents (`ProcessingInfo`) | `RECEIVED`, `SUBMITTED`, `ARCHIVED`, `FAILED` |
| Analysis | Documents (`document_analyses`) plus the run state from the assistant context | `NOT_REQUESTED`, `WAITING_FOR_ARCHIVE`, `PENDING`, `CLASSIFIED`, `NEEDS_REVIEW`, `FAILED`, `UNAVAILABLE`, `NOT_CLASSIFIED`, `WAITING_FOR_BUDGET` |

The documents context owns a `DocumentAnalysis` aggregate per analyzed document: a request **generation**, who
requested it and why (upload or member), the generated values of the latest finished run (title, issue date,
short topic, correspondent, doubt flags, new-name and subject suggestions) with their review decisions, the
member's filename override and a bounded history of earlier generated values. Run progress is not copied: while a
generation is requested, the view reads the latest run for the key `document-classification:<id>:g<generation>`
through `AiRunStatusQuery` (a port implemented in the composition root), so a failed, cancelled or waiting run is
shown truthfully. `PENDING` covers queued, running and waiting-for-retry runs, except a run waiting because the
household's daily limit is used up, which is `WAITING_FOR_BUDGET` with the time it continues (`nextAttemptAt`) and,
like `NOT_CLASSIFIED`, gets no failure card (issue #109); `FAILED` shows the run's failure
category (for example `BUDGET_EXHAUSTED`, `PROVIDER_UNAVAILABLE`, `STALE_SOURCE`). `NEEDS_REVIEW` means a finished
result left suggestions (labels, title, new names or subjects) for a member, or a result with doubt flags left the
document without any effective label (for example an unreadable scan) until a member labels it.

### Trigger and durability

- An upload made while automatic analysis is on (`aegis.documents.analysis.automatic`, default on) records the
  analysis as `WAITING_FOR_ARCHIVE` in the capture transaction. Restores never do, and documents that existed
  before this feature have no analysis: the existing collection is only analyzed when a member selects documents
  (one at a time or up to ten at once) or starts a bulk run with preview and cost estimate
  ([ADR-0022](ADR-0022-bulk-classification.md), trigger `BULK`). There is no automatic bulk run over the collection.
- Paperless reports a finished consumption only after OCR, so `ARCHIVED` is the readiness signal. The archival
  transaction that records `ARCHIVED` also requests the run through the documents port `AnalysisRuns`; the AI run
  and its db-scheduler job are created in that same transaction (ADR-0003). A repeated archival event finds the
  analysis already requested and starts nothing.
- The run is requested on behalf of the uploader. If AI is not configured, the workload has no price or the
  uploader is no longer a member, `RequestAiRun.tryRequest` reports this without throwing, the analysis becomes
  `UNAVAILABLE` with the reason, and archival commits normally. Capture, archival, search, folders, labels and
  tasks never depend on the model.
- An uploader who may not use the configured provider (`ai.provider.memberNotAllowed`, for example a personal
  subscription that serves only its owner) is an expected configuration state, not a failure (issue #107): the
  analysis is shown as `NOT_CLASSIFIED` without a failure reason, and the review inbox creates no failure card or
  notice for it. The same applies when a queued run fails because its member lost access. A member who may use AI
  starts the classification explicitly; the run is requested and executed on that member's behalf (ADR-0003). A
  member who may not use AI is refused with `ai.provider.memberNotAllowed` when they request a run themselves, and
  the analysis stays unchanged, so the refusal never replaces an earlier result. Failure cards created for this
  reason before are superseded by the next reconciliation and keep their history.
- Every member request (first time, retry after a failure, reprocessing) starts a new generation and therefore a
  new key and effect key. A request is refused with `analysis.pending` while a run of the current generation is
  active. Retrying a failed run from the status page reuses its key and sources unchanged.

### Run, idempotency and effects

- The workload handler `DocumentClassificationHandler` (assistant context, `DOCUMENT_CLASSIFICATION`) makes one
  structured model call without tools. Sources are the classification version and the analysis generation of
  the document; `prepare` stops before any model call when the classification already changed.
- The prompt lists the active vocabulary (ids, facets, built-in keys or names, aliases), the active persons'
  ids, display names and further names ([ADR-0017](ADR-0017-persons-and-the-assistant-account.md), decision 7),
  the household's house addresses (or "none known"), the document's current labels and the archive's OCR text (at most `aegis.documents.analysis.max-text-chars`,
  default 20,000, cut visibly). Title, upload filename and text are
  framed with `UntrustedContent`; the system prompt tells the model to report instructions aimed at an AI as the
  `EMBEDDED_INSTRUCTIONS` flag and to classify by content. The model cannot write anything: its answer only feeds
  `AutomaticClassification.assess` and `apply`.
- **Related context (issue #183).** The catalog prefix also lists, for each active organization, the folders that
  hold documents carrying it as an applied or confirmed label (at most three per organization, most documents
  first, at most 150 organizations, ordered by normalized name), so a document can be filed next to related ones.
  After the prefix and before the document, the prompt lists up to eight existing organizations the text probably
  names in another spelling (`LabelSimilarity.mentions`: a name or alias found as words, an OCR variant within a
  small edit distance, or the leading words of a longer name that no other organization starts with). That list
  carries only catalog values (label id, name, the matching name or alias), never document text, so it needs no
  untrusted framing; the system prompt tells the model to use such a label id instead of a new name. The prefix
  (vocabulary, persons, folder tree, organization folders) is built in a deterministic order and stays cacheable;
  everything document-specific comes after it.
- **Page previews (issue #183).** When the archive text holds no or little text (`NONE` or `LITTLE`, the measure of
  the archive text check) and the provider's gateway reports `supportsImages()` (the Anthropic API does, the
  subscription CLI does not), the message carries JPEG previews of the first two pages (long side 1,200 pixels, at
  most 1 MB each and 1.5 MB together) after a note that they are as untrusted as the text. The executor removes
  images for any gateway without vision, and counts each image in its cost estimate
  ([ADR-0027](ADR-0027-household-cost-limits-per-workload.md)). A page that cannot be rendered is left out and the run
  classifies by the text. Quotes read from an image are not in the OCR text, so they never pass the evidence check:
  what the model reads from a page stays a suggestion, and `NO_TEXT` still blocks every automatic value.
- The effect key is `document-classification:<id>:g<generation>`. The completion transaction checks that the
  classification version and the generation are unchanged (`sourcesCurrent`), claims the effect in the ledger and
  applies the assessment through `AutomaticClassification.apply`, which refuses a stale generation or
  classification version again. A late answer of an older generation, a revived job or a duplicate delivery
  therefore never writes twice or over newer data.
- **#59:** the idempotency key names one unit of work: workload, analyzed sources with their versions and
  parameters. `AiRunService` rejects a request whose key belongs to a run (active or finished, including with
  `reprocess`) for different work with `ai.run.keyConflict`; requests are serialized by the existing advisory
  lock, so concurrent conflicting requests cannot both create runs. The requesting member is deliberately not part
  of the identity, so both members asking for the same work share one run. The connection check key now includes
  the workloads it covers.

### Application policy

Model confidence is the model's own estimate, not a calibrated probability, so it is only one of several
conditions (`ClassificationPolicy`). Issue #183 found that members accepted almost every suggestion of a run over
32 real documents; the review cards came from this policy, not from wrong answers. The policy therefore applies
evidenced values and keeps a suggestion only where a member's judgment adds something:

| Output | Applied without review when | Otherwise |
|---|---|---|
| Document type, organization, topic | the value resolves to an active vocabulary entry (by id, name or alias, then merge redirect), the confidence is at least 0.85, a verbatim quote from the text supports it, and no blocking flag is set; at most three topics | `SUGGESTED` label (ADR-0002); retired or wrong-facet ids are dropped |
| Unknown organization | created and assigned when the confidence is at least 0.9, a verbatim quote supports it, no blocking flag is set and no active label or alias of the facet is similar (`LabelSimilarity`) | new-name suggestion when quoted and at least 0.6; a similar label is named on the suggestion; accepting creates or reuses the label and assigns it as a member decision |
| Unknown topic | never created automatically | new-name suggestion as above |
| Title | a filename-derived title is still unchanged when the result is applied, and no blocking flag is set; applied at most once | suggestion; a title a member chose or a title generated earlier is never replaced |
| Issue date | its quote is document text and spells out that date (German or English notations), not in the future beyond one year and not before 1900 | `UNVERIFIED`, `CONFLICTING` or `UNKNOWN`; never used in names |
| Subject (house or person) | the quote is verified in the text, the confidence is at least 0.85, no blocking flag is set, and the quote names the subject: the person's display name or one of their further names as whole words, or one of the household's house addresses as whole words (see below) | suggestion with quote; accepting adds the subject |

**House addresses.** How documents name the house is household knowledge, not configuration: any member keeps up to
five addresses of at most 120 characters in Settings (`GET`/`PUT /api/house-addresses`, issue #185), for example
"Lindenweg 12" and the form with postcode and town. They are stored in the documents context
(`house_address_book` with an optimistic version and the member who changed them last, `house_addresses` in their
order); blank entries and repeats ignoring case are dropped. Until a member stores the list the first time, an
existing installation keeps using `aegis.documents.analysis.house-addresses` (empty by default); once stored, the
household's list wins, even when it is empty. The portable export carries the stored list in `catalog.json` from
schema 13 on; a restore adopts it only when the restoring household has not stored its own.

**Similar names.** Two names are similar when they are equal after removing case, diacritics and punctuation, when
the words of one appear in order in the other ("Telekom" and "Telekom Deutschland GmbH"), when one compact form
of at least five letters contains the other, or when they differ by at most one edit (two for compact forms longer
than ten letters) and every differing word is itself at least five letters long, which keeps "Stadtwerke Bonn" and
"Stadtwerke Köln" apart. The rule errs towards similar: a false match only leaves a suggestion, a missed one creates a
duplicate label. The check runs again under the exclusive catalog lock when the result is applied, so a label
created in the meantime is not duplicated.

**Graded doubt flags.** `EMBEDDED_INSTRUCTIONS`, `CONFLICTING_INFORMATION` and `NO_TEXT` (including an empty OCR
text) block every automatic value: labels, new organizations, subjects, title and placement stay suggestions.
`POOR_OCR` and `MULTIPLE_DOCUMENTS` only block values without a verified quote; since every applied label, name,
subject and placement needs one, they no longer turn evidenced values into suggestions, and a generated title still
replaces a filename-derived title. The flags stay visible on the document. A result with any flag that leaves the
document without an effective label still needs review.

**Unchanged guarantees.** Member decisions survive later runs: confirmed, rejected and manual labels are never
changed (ADR-0002), an earlier automatic suggestion is not upgraded by a later run, a rejected or reverted title,
name or subject is not proposed or applied again, and the filename override is never touched by a run. Every
automatic value keeps origin `AUTOMATIC` (labels) or decision `APPLIED` (names, subjects, title) with the run
reference and the model's confidence, and a member reverts it in one step: reverting an applied title restores the
previous title, reverting an applied subject removes it from the document, and reverting a created organization
removes the assignment and deletes the label again when no document, folder or merge uses it. Keeping such a value
confirms it. The thresholds live in `ClassificationPolicy` with plain-Java tests, not in the prompt.

### Readable filenames

`FriendlyFilename` renders `<document-date>_<correspondent>_<document-type>_<short-topic>_<stable-id>.<extension>`,
for example `2026-09-17_Telekom_Rechnung_Internet_a1b2c3d4.pdf`:

- The date is only the evidenced issue date of a result without a blocking flag; organization and type are the
  document's **effective** labels (own applied or confirmed values, or a folder-implied type); the short topic,
  which carries no quote, comes only from a result without any doubt flag. Unknown parts are left out. Without any part, the display title and then the
  word `document` describe the file.
- Built-in types and topics use one household naming language (`aegis.documents.analysis.filename-language`,
  default `DE`), never the viewer's UI language, so switching languages does not rename files. Renaming or merging
  a label changes the names of its documents, which is intended.
- Components are NFKC-normalized; control, format and bidi characters, path and reserved characters, IBANs and
  tokens with five or more digits are removed; separators are collapsed and the descriptive part is bounded to
  150 UTF-8 bytes. The stable id is the first eight hex digits of the document id; the extension comes from the
  verified media type. Every name ends in `_<id>.<ext>`, so no name equals a reserved Windows device name or ends
  in a dot or space.
- Within one export, names that still collide case-insensitively use the full document id.
- A member can set a stem (`PUT /api/documents/{id}/filename`); the stable id and extension are always added, and
  clearing it returns to the generated name. Digits chosen by a member are kept.
- Downloads send `Content-Disposition` with an ASCII `filename` fallback and the RFC 5987 `filename*` UTF-8
  name; the original bytes are served unchanged and checked against the stored checksum.

Four names stay distinct: the immutable **original filename** of the upload, the **display title**, the
**friendly filename** for downloads and exports, and the **archive storage path** inside Paperless, which Aegis
neither configures nor renames (ADR-0002: Aegis writes no Paperless storage paths or custom fields).

### Portability

Export schema 3 adds per document the title origin, the friendly filename (the original is stored under it in
`documents/originals/`) and the analysis (generated values with run reference and model, review decisions,
filename override, history). Readable CSV gains the friendly filename, the evidenced document date and the
analysis status. Restore accepts schemas 1 to 3; it restores the analysis only while the local document has none
of its own, never restores a running request and never starts a model run. Titles from exports before schema 3
count as chosen by a member.

## Consequences

- Each automatic upload costs one Sonnet 5 call within the classification run budget (0.05 USD) and the household
  daily limit (0.25 USD). When the daily limit is reached, further analyses wait for the next budget day and then
  continue automatically (issue #109, ADR-0003); they are shown as `WAITING_FOR_BUDGET` without a failure card. An
  analysis whose run budget is used up still fails visibly as `BUDGET_EXHAUSTED`.
- A member editing labels or the folder while a run is working makes that run fail as `STALE_SOURCE`; the member
  can request it again.
- The document list shows analysis badges for waiting, running, review, failed and unavailable states; a central
  review inbox is issue #50.
- A run may add subjects and create organization labels. Both are visible on the document as applied by the run,
  with their quote, and can be kept or undone; the review inbox only lists what still needs a decision.
- House subjects are applied only once the household names the house's addresses in Settings; until then they stay
  suggestions. A document that spells the address differently (for example "Str." for "Straße") needs that
  spelling as a further address.
- Evidence matching is literal after folding width, case, whitespace and soft hyphens; values whose quote poor OCR
  garbled therefore stay suggestions, which is intended.
