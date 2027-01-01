using System.IO;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Microsoft.Data.Sqlite;

namespace UltimateRemote;

internal sealed record Peer(string Name, string Fingerprint, int Priority = 0);
internal sealed class Identity : IDisposable
{
    private readonly SqliteConnection db;
    private readonly ECDsaCng key;
    public X509Certificate2 Certificate { get; }
    public Identity()
    {
        const string keyName = "UltimateRemote.Host.v1";
        using var cng = CngKey.Exists(keyName) ? CngKey.Open(keyName) :
            CngKey.Create(CngAlgorithm.ECDsaP256, keyName, new CngKeyCreationParameters {
                ExportPolicy = CngExportPolicies.None, KeyUsage = CngKeyUsages.Signing
            });
        key = new ECDsaCng(cng);
        var req = new CertificateRequest("CN=Ultimate Remote", key, HashAlgorithmName.SHA256);
        req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection { new("1.3.6.1.5.5.7.3.1") }, false));
        Certificate = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(2));
        SQLitePCL.raw.SetProvider(new SQLitePCL.SQLite3Provider_winsqlite3());
        var dir = Directory.CreateDirectory(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"UltimateRemote"));
        db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = Path.Combine(dir.FullName,"peers.db"), Pooling = false }.ToString());
        db.Open();
        using var cmd = db.CreateCommand();
        // Keep the original three-column table intact so an older host can
        // still read and insert peers. Existing approvals inherit priority 0.
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS peers(fingerprint TEXT PRIMARY KEY, label TEXT NOT NULL, approved TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS peer_priority(
                fingerprint TEXT NOT NULL PRIMARY KEY,
                priority INTEGER NOT NULL CHECK(priority BETWEEN 0 AND 100));
            CREATE TRIGGER IF NOT EXISTS forget_peer_priority AFTER DELETE ON peers
            BEGIN
                DELETE FROM peer_priority WHERE fingerprint = OLD.fingerprint;
            END;
            """;
        cmd.ExecuteNonQuery();
    }
    public IReadOnlyList<Peer> List()
    {
        using var cmd = db.CreateCommand();
        cmd.CommandText = """
            SELECT label,fingerprint,COALESCE(priority,0)
            FROM peers LEFT JOIN peer_priority USING(fingerprint)
            ORDER BY label, fingerprint
            """;
        using var rows = cmd.ExecuteReader();
        var result = new List<Peer>();
        while (rows.Read()) result.Add(new Peer(rows.GetString(0),rows.GetString(1),rows.GetInt32(2)));
        return result;
    }
    public int Priority(string peer)
    {
        using var cmd = db.CreateCommand();
        cmd.CommandText = "SELECT priority FROM peer_priority WHERE fingerprint = $id";
        cmd.Parameters.AddWithValue("$id", peer);
        return Convert.ToInt32(cmd.ExecuteScalar() ?? 0L);
    }
    public void SetPriority(string peer, int priority)
    {
        if (priority is < 0 or > 100) throw new ArgumentOutOfRangeException(nameof(priority));
        using var cmd = db.CreateCommand();
        cmd.CommandText = """
            INSERT OR REPLACE INTO peer_priority(fingerprint,priority)
            SELECT fingerprint,$priority FROM peers WHERE fingerprint = $id
            """;
        cmd.Parameters.AddWithValue("$id", peer);
        cmd.Parameters.AddWithValue("$priority", priority);
        if (cmd.ExecuteNonQuery() != 1) throw new InvalidOperationException("The selected device is no longer paired.");
    }
    public void Store(string fingerprint, string? name)
    {
        using var cmd = db.CreateCommand();
        cmd.CommandText = name == null ? "DELETE FROM peers WHERE fingerprint = $id" :
            """
            INSERT INTO peers(fingerprint,label,approved) VALUES ($id, $name, datetime('now'))
            ON CONFLICT(fingerprint) DO UPDATE SET label=excluded.label, approved=excluded.approved
            """;
        cmd.Parameters.AddWithValue("$id", fingerprint);
        if (name != null) cmd.Parameters.AddWithValue("$name", name);
        cmd.ExecuteNonQuery();
    }
    public void Dispose() { db.Dispose(); Certificate.Dispose(); key.Dispose(); }
}
