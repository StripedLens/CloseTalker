import Foundation
import SQLite3
import Shared

private let SQLITE_TRANSIENT = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

/// Native iOS SQLite3 implementation of the shared KMP `SqliteDriver` contract.
/// Stores peers, threads, messages, outbox retry state, and delivery states strictly on-device.
final class IosSqliteDriver: SqliteDriver {
    private var db: OpaquePointer?

    init(databaseName: String = ChatDatabaseSchema.shared.DATABASE_NAME) {
        let fm = FileManager.default
        let supportDir = (try? fm.url(
            for: .applicationSupportDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        )) ?? fm.temporaryDirectory
        let dbUrl = supportDir.appendingPathComponent(databaseName)
        var handle: OpaquePointer?
        if sqlite3_open_v2(
            dbUrl.path,
            &handle,
            SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX,
            nil
        ) == SQLITE_OK {
            self.db = handle
        } else {
            if let handle { sqlite3_close(handle) }
            self.db = nil
        }
    }

    deinit {
        close()
    }

    func execute(sql: String, args: [String?]) {
        guard let db else { return }
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            return
        }
        defer { sqlite3_finalize(stmt) }
        bind(args: args, to: stmt)
        sqlite3_step(stmt)
    }

    func query(sql: String, args: [String?]) -> [[String?]] {
        guard let db else { return [] }
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            return []
        }
        defer { sqlite3_finalize(stmt) }
        bind(args: args, to: stmt)

        var rows: [[String?]] = []
        let columnCount = Int(sqlite3_column_count(stmt))
        while sqlite3_step(stmt) == SQLITE_ROW {
            var row: [String?] = []
            row.reserveCapacity(columnCount)
            for col in 0..<columnCount {
                if sqlite3_column_type(stmt, Int32(col)) == SQLITE_NULL {
                    row.append(nil)
                } else if let cText = sqlite3_column_text(stmt, Int32(col)) {
                    row.append(String(cString: cText))
                } else {
                    row.append(nil)
                }
            }
            rows.append(row)
        }
        return rows
    }

    func close() {
        if let db {
            sqlite3_close(db)
            self.db = nil
        }
    }

    private func bind(args: [String?], to stmt: OpaquePointer) {
        for (index, arg) in args.enumerated() {
            let bindIndex = Int32(index + 1)
            if let value = arg {
                sqlite3_bind_text(stmt, bindIndex, value, -1, SQLITE_TRANSIENT)
            } else {
                sqlite3_bind_null(stmt, bindIndex)
            }
        }
    }
}
