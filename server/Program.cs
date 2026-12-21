using System.Security.Cryptography;
using System.Text;
using Microsoft.Data.Sqlite;

var builder = WebApplication.CreateBuilder(args);
var server = builder.Configuration.GetSection("Server");
var dataPath = Path.GetFullPath(server["DatabasePath"] ?? "data/company-guard.db");
var attachmentsPath = Path.GetFullPath(server["AttachmentsPath"] ?? "data/attachments");
Directory.CreateDirectory(Path.GetDirectoryName(dataPath)!);
Directory.CreateDirectory(attachmentsPath);

var connectionString = new SqliteConnectionStringBuilder
{
    DataSource = dataPath,
    Mode = SqliteOpenMode.ReadWriteCreate,
    Cache = SqliteCacheMode.Shared,
    Pooling = true,
    ForeignKeys = true
}.ToString();

await Database.InitializeAsync(connectionString);

var app = builder.Build();
app.Use(async (context, next) =>
{
    context.Response.Headers["X-Content-Type-Options"] = "nosniff";
    context.Response.Headers["X-Frame-Options"] = "DENY";
    context.Response.Headers["Referrer-Policy"] = "no-referrer";
    await next();
});

app.MapGet("/health/live", () => Results.Ok(new { status = "alive" }));
app.MapGet("/health/ready", async () =>
{
    await using var db = new SqliteConnection(connectionString);
    await db.OpenAsync();
    await using var cmd = db.CreateCommand();
    cmd.CommandText = "SELECT 1";
    await cmd.ExecuteScalarAsync();
    return Results.Ok(new { status = "ready", database = "connected" });
});

app.MapGet("/api/v1/setup/status", async () =>
{
    await using var db = new SqliteConnection(connectionString);
    await db.OpenAsync();
    await using var cmd = db.CreateCommand();
    cmd.CommandText = "SELECT EXISTS(SELECT 1 FROM users WHERE role = 'OWNER' AND is_active = 1)";
    var configured = Convert.ToInt32(await cmd.ExecuteScalarAsync()) == 1;
    return Results.Ok(new { ownerConfigured = configured, setupRequired = !configured });
});

app.MapPost("/api/v1/setup/owner", async (OwnerSetup request) =>
{
    if (string.IsNullOrWhiteSpace(request.CompanyName) ||
        string.IsNullOrWhiteSpace(request.OwnerName) ||
        string.IsNullOrWhiteSpace(request.Email) ||
        request.Password is null || request.Password.Length < 12)
        return Results.BadRequest(new { error = "Nom société, nom propriétaire, e-mail et mot de passe (12 caractères minimum) obligatoires." });

    var salt = RandomNumberGenerator.GetBytes(16);
    var passwordHash = Rfc2898DeriveBytes.Pbkdf2(request.Password, salt, 600_000, HashAlgorithmName.SHA256, 32);
    await using var db = new SqliteConnection(connectionString);
    await db.OpenAsync();
    await using var tx = await db.BeginTransactionAsync();
    await using (var check = db.CreateCommand())
    {
        check.Transaction = (SqliteTransaction)tx;
        check.CommandText = "SELECT EXISTS(SELECT 1 FROM users WHERE role='OWNER' AND is_active=1)";
        if (Convert.ToInt32(await check.ExecuteScalarAsync()) == 1)
            return Results.Conflict(new { error = "Le propriétaire est déjà configuré." });
    }
    var companyId = Guid.NewGuid().ToString();
    var userId = Guid.NewGuid().ToString();
    await using (var cmd = db.CreateCommand())
    {
        cmd.Transaction = (SqliteTransaction)tx;
        cmd.CommandText = """
          INSERT INTO companies(id,name,created_at) VALUES($company,$name,$now);
          INSERT INTO users(id,company_id,display_name,email,password_salt,password_hash,role,is_active,created_at)
          VALUES($user,$company,$owner,$email,$salt,$hash,'OWNER',1,$now);
          INSERT INTO audit_logs(id,company_id,actor_user_id,action,target_type,target_id,created_at)
          VALUES($audit,$company,$user,'OWNER_SETUP','company',$company,$now);
          """;
        cmd.Parameters.AddWithValue("$company", companyId);
        cmd.Parameters.AddWithValue("$name", request.CompanyName.Trim());
        cmd.Parameters.AddWithValue("$user", userId);
        cmd.Parameters.AddWithValue("$owner", request.OwnerName.Trim());
        cmd.Parameters.AddWithValue("$email", request.Email.Trim().ToLowerInvariant());
        cmd.Parameters.AddWithValue("$salt", Convert.ToBase64String(salt));
        cmd.Parameters.AddWithValue("$hash", Convert.ToBase64String(passwordHash));
        cmd.Parameters.AddWithValue("$now", DateTimeOffset.UtcNow.ToString("O"));
        cmd.Parameters.AddWithValue("$audit", Guid.NewGuid().ToString());
        await cmd.ExecuteNonQueryAsync();
    }
    await tx.CommitAsync();
    return Results.Created("/api/v1/setup/status", new { companyId, userId, message = "Espace propriétaire créé." });
});

app.MapPost("/api/v1/auth/login", async (LoginRequest request) =>
{
    if (string.IsNullOrWhiteSpace(request.Email) || string.IsNullOrEmpty(request.Password))
        return Results.BadRequest(new { error = "Identifiants obligatoires." });
    await using var db = new SqliteConnection(connectionString);
    await db.OpenAsync();
    await using var cmd = db.CreateCommand();
    cmd.CommandText = """
      SELECT id,company_id,display_name,password_salt,password_hash,role
      FROM users WHERE email=$email AND is_active=1 LIMIT 1
      """;
    cmd.Parameters.AddWithValue("$email", request.Email.Trim().ToLowerInvariant());
    await using var reader = await cmd.ExecuteReaderAsync();
    if (!await reader.ReadAsync()) return Results.Unauthorized();
    var id = reader.GetString(0);
    var companyId = reader.GetString(1);
    var name = reader.GetString(2);
    var salt = Convert.FromBase64String(reader.GetString(3));
    var expected = Convert.FromBase64String(reader.GetString(4));
    var role = reader.GetString(5);
    var actual = Rfc2898DeriveBytes.Pbkdf2(request.Password, salt, 600_000, HashAlgorithmName.SHA256, 32);
    if (!CryptographicOperations.FixedTimeEquals(actual, expected)) return Results.Unauthorized();
    var tokenBytes = RandomNumberGenerator.GetBytes(32);
    var token = Convert.ToBase64String(tokenBytes).TrimEnd('=').Replace('+','-').Replace('/','_');
    var tokenHash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(token)));
    var expires = DateTimeOffset.UtcNow.AddHours(12);
    await reader.CloseAsync();
    await using var save = db.CreateCommand();
    save.CommandText = "INSERT INTO server_sessions(id,user_id,token_hash,expires_at,created_at) VALUES($id,$user,$hash,$expires,$now)";
    save.Parameters.AddWithValue("$id", Guid.NewGuid().ToString());
    save.Parameters.AddWithValue("$user", id);
    save.Parameters.AddWithValue("$hash", tokenHash);
    save.Parameters.AddWithValue("$expires", expires.ToString("O"));
    save.Parameters.AddWithValue("$now", DateTimeOffset.UtcNow.ToString("O"));
    await save.ExecuteNonQueryAsync();
    return Results.Ok(new { accessToken = token, tokenType = "Bearer", expiresAt = expires, user = new { id, companyId, name, role } });
});

var host = server["BindAddress"] ?? "127.0.0.1";
var port = int.TryParse(server["Port"], out var configuredPort) ? configuredPort : 5080;
app.Urls.Clear();
app.Urls.Add($"http://{host}:{port}");
await app.RunAsync();

record OwnerSetup(string CompanyName, string OwnerName, string Email, string Password);
record LoginRequest(string Email, string Password);

static class Database
{
    public static async Task InitializeAsync(string connectionString)
    {
        await using var db = new SqliteConnection(connectionString);
        await db.OpenAsync();
        await using var cmd = db.CreateCommand();
        cmd.CommandText = """
          PRAGMA journal_mode=WAL;
          PRAGMA synchronous=FULL;
          PRAGMA foreign_keys=ON;
          CREATE TABLE IF NOT EXISTS schema_migrations(
            version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);
          CREATE TABLE IF NOT EXISTS companies(
            id TEXT PRIMARY KEY, name TEXT NOT NULL, created_at TEXT NOT NULL);
          CREATE TABLE IF NOT EXISTS users(
            id TEXT PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id),
            display_name TEXT NOT NULL, email TEXT NOT NULL COLLATE NOCASE UNIQUE,
            password_salt TEXT NOT NULL, password_hash TEXT NOT NULL,
            role TEXT NOT NULL CHECK(role IN ('OWNER','ADMIN','MANAGER','READER')),
            is_active INTEGER NOT NULL DEFAULT 1 CHECK(is_active IN (0,1)),
            created_at TEXT NOT NULL);
          CREATE TABLE IF NOT EXISTS server_sessions(
            id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            token_hash TEXT NOT NULL UNIQUE, expires_at TEXT NOT NULL,
            revoked_at TEXT, created_at TEXT NOT NULL);
          CREATE INDEX IF NOT EXISTS ix_sessions_user ON server_sessions(user_id,expires_at);
          CREATE TABLE IF NOT EXISTS devices(
            id TEXT PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id),
            user_id TEXT NOT NULL REFERENCES users(id), device_name TEXT NOT NULL,
            platform TEXT NOT NULL, revoked_at TEXT, last_seen_at TEXT, created_at TEXT NOT NULL);
          CREATE TABLE IF NOT EXISTS sync_operations(
            idempotency_key TEXT PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id),
            device_id TEXT REFERENCES devices(id), entity_type TEXT NOT NULL,
            entity_id TEXT NOT NULL, operation TEXT NOT NULL, payload_json TEXT NOT NULL,
            base_version INTEGER NOT NULL, applied_at TEXT NOT NULL);
          CREATE TABLE IF NOT EXISTS audit_logs(
            id TEXT PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id),
            actor_user_id TEXT REFERENCES users(id), action TEXT NOT NULL,
            target_type TEXT NOT NULL, target_id TEXT NOT NULL, created_at TEXT NOT NULL);
          INSERT OR IGNORE INTO schema_migrations(version,applied_at)
            VALUES(1,strftime('%Y-%m-%dT%H:%M:%fZ','now'));
          """;
        await cmd.ExecuteNonQueryAsync();
    }
}
