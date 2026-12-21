# COMPANY GUARD — المرحلة الأولى: قاعدة Supabase التجريبية (PostgreSQL + RLS + Storage + المزامنة)

> هذه المرحلة **تجريبية فقط**. لم يُلمس `main`، ولم يتغيّر خادم Node.js الحالي ولا قواعد SQLite المحلية في Windows وAndroid، ولم تُرحَّل أي بيانات مستخدمين حقيقية. كل العمل على الفرع `feature/supabase-phase1-schema-rls`.

---

## 1. ما تم إنجازه

### 1.1 بنية PostgreSQL النهائية

الملفات في `supabase/migrations/` (استُبدلت الملفات القديمة غير المجرَّبة):

| الملف | المحتوى |
|---|---|
| `20261221000100_core_schema.sql` | `profiles`، `companies`، `company_members`، `invitations`، `connected_devices`، `pairing_tokens`، `business_records`، `sync_operations`، `sync_conflicts`، `documents`، `reminder_states`، `audit_logs` + الفهارس + trigger يزيد `version` و`updated_at` تلقائياً |
| `20261221000200_rbac_helpers.sql` | دوال العضوية والأدوار (`is_company_member`، `can_write_company`، `can_manage_company`، `is_company_owner`…) + `normalize_entity_type` + `compute_invoice_totals` |
| `20261221000300_rls_policies.sql` | سياسات RLS على كل الجداول + منع `anon` + صلاحيات `authenticated` / `service_role` |
| `20261221000400_storage_policies.sql` | Bucket خاص `company-documents` (15 ميغابايت كحد أقصى) + سياسات القراءة والرفع والحذف حسب دور المستخدم ومسار `<company_id>/...` |
| `20261221000500_rpc_functions.sql` | كل الدوال: `create_company`، `get_my_workspaces`، `create_invitation`، `redeem_invitation`، `revoke_invitation`، `set_member_role`، `remove_member`، `register_device`، `set_device_approval`، `create_pairing_token`، `revoke_pairing_token`، `claim_pairing_token`، `register_document`، `sync_push`، `sync_pull` |

**قرار التصميم المتوافق مع البيانات الحالية:**

- بيانات الشركات والموظفين والمركبات والعقود والفواتير... تبقى في جدول واحد `business_records` بحقل `payload_json` (JSONB) بنفس أسماء الحقول (`camelCase`) المستعملة في تطبيقي Windows وAndroid وفي خادم Node.js. هذا يحفظ عقود التطبيقين ويجعل المزامنة والترحيل المباشر ممكنين دون إعادة كتابة النماذج.
- التواريخ تبقى أرقام ميلي ثانية (`BIGINT`) كما في SQLite/Room. المبالغ والكميات أصبحت `NUMERIC` دقيقة.
- الحقول المنطقية أصبحت `boolean` حقيقية.
- الأنواع المسموحة تُتحقق بقيود CHECK، وأسماء الوحدات الفرنسية القادمة من سلة المهملات (مثل `EMPLOYÉ`، `VÉHICULE`) تُحوَّل تلقائياً إلى الأنواع القياسية (`EMPLOYEE`، `VEHICLE`…).
- لا توجد أي إضافة خارجية (بدون pgcrypto)؛ `gen_random_uuid()` و`sha256()` و`convert_to()` أصلية في PostgreSQL.

### 1.2 الشركات والعضويات والأدوار

- `companies` = المؤسسة. المستخدم يمكنه الانتماء إلى عدة مؤسسات (لذلك يعمل التطبيق نفسه لعدة شركات).
- `company_members` يربط `auth.users` بالمؤسسة مع الدور: `PROPRIÉTAIRE`، `ADMIN`، `GESTIONNAIRE`، `LECTEUR`، وحالة التفعيل.
- الأدوار والقواعد:
  - `LECTEUR`: قراءة فقط، لا يمكنه الرفع أو الكتابة أو الإدارة.
  - `GESTIONNAIRE`: كتابة السجلات ورفع المستندات، دون إدارة الأعضاء أو الأجهزة.
  - `ADMIN`: إدارة الأعضاء (ما عدا الأدوار العليا)، الدعوات، الأجهزة، حذف السجلات، حذف مستندات Storage.
  - `PROPRIÉTAIRE`: كل شيء + منح/سحب دور `ADMIN` و`PROPRIÉTAIRE`. لا يمكن إزالة أو تخفيض آخر مالك.
- **الدعوات**: `create_invitation` تُنشئ رمزاً عشوائياً 256 بت، يُخزَّن فقط كبصمة SHA-256، صلاحيته 72 ساعة افتراضياً. `redeem_invitation` تقبله فقط إذا كان البريد المسجَّل في Supabase Auth مطابقاً لبريد الدعوة، وتضيف العضوية بالدور المحدد. يُرفض: رمز خاطئ، منتهٍ، ملغى، مستعمل، أو بريد مختلف.
- **الجلسات والمصادقة**: يتولاها Supabase Auth (تسجيل، تحقق بريد، استعادة كلمة مرور، تجديد رموز). التطبيق يحل المؤسسة بعد الدخول عبر `get_my_workspaces()`.

### 1.3 قواعد RLS (عزل الشركات)

- كل الجداول عليها RLS. `anon` محروم من كل شيء.
- القراءة: الأعضاء النشطون في نفس `company_id` فقط.
- الكتابة: `can_write_company`؛ الحذف والإدارة: `can_manage_company` أو RPC يتحقق من الدور.
- الكتابات الحساسة (إنشاء شركة، دعوات، أدوار، أجهزة، QR، مزامنة، مستندات، تدقيق) لا تُقبل إلا عبر دوال `SECURITY DEFINER` تتحقق من `auth.uid()` والعضوية والدور.
- `service_role` (Edge Functions فقط) يتجاوز RLS. **لا يُوضع أبداً في التطبيق.**

### 1.4 Storage

- Bucket `company-documents` **خاص** (غير عام) بحد 15 ميغابايت وأنواع محددة.
- المسار إلزامي: `<company_id>/<document_id>_<file_name>`. السياسات تستخرج أول مجلد وتقارنه بعضوية المستخدم ودوره:
  - قراءة: أي عضو نشط.
  - رفع/تعديل: `PROPRIÉTAIRE`/`ADMIN`/`GESTIONNAIRE`.
  - حذف: `PROPRIÉTAIRE`/`ADMIN`.
- `register_document` تسجّل بيانات المستند (SHA-256، الحجم، النوع، المسار) بعد الرفع، وترفض أي مسار لا يبدأ بمعرّف شركة المستخدم.

### 1.5 تصميم المزامنة (رفع وسحب فعليان)

**الرفع `sync_push(company_id, device_id, operations)`**
- المدخلات بنفس عقد التطبيقات الحالي: `idempotencyKey`، `entityType`، `entityId`، `operation`، `payload`.
- التحقق: العضوية ودور الكتابة، الجهاز (إن وُجد: يجب أن يكون له، غير ملغى، ومُعتمداً)، الحد الأقصى 500 عملية في الإرسال.
- لكل عملية:
  - مفتاح منع التكرار موجود مسبقاً ← `DUPLICATE` (لا يتكرر السجل).
  - إصدار العميل ≤ إصدار الخادم ← `CONFLICT` مع `serverVersion`، وتُسجَّل في `sync_conflicts` لحلها لاحقاً.
  - `CREATE/UPDATE/UPSERT` ← تطبيق مع زيادة الإصدار وحفظ `id` و`companyId` و`version` و`updatedAt`.
  - الفواتير: يعيد الخادم حساب `subtotalHt` (بعد الخصم) و`vatAmount` و`totalTtc` بدقة سنتيم، ويتجاهل قيم العميل.
  - `SOFT_DELETE` ← tombstone. `HARD_DELETE` ← tombstone أيضاً حتى تصل الحقيقة لكل الأجهزة ولا تُفقد بيانات بصمت. `RESTORE` يعيد التفعيل.
  - `APPLIED` / `CONFLICT` تُسجَّل في `sync_operations`، والنتيجة تعيد `id` و`idempotencyKey` و`status` و`version`.

**السحب `sync_pull(company_id, since, since_type, since_id, limit)`**
- يُرجع التغييرات منذ المؤشر بترتيب `(updated_at, entity_type, id)` مع حذوف `isDeleted` و`deletedAt`.
- الاستجابة: `{ serverTime, changes[], count, hasMore, nextCursor }`.
- المؤشر المركّب `nextCursor` يمنع فقدان أو تكرار السجلات عند تساوي الطوابع الزمنية بين صفحات. العملاء القدامى الذين يرسلون `since` فقط ما زالوا يعملون، لكن يُنصح باستعمال `nextCursor`.
- `sync_pull` مخصص للأعضاء فقط ويرفض شركة أخرى.

**ما يلزم لاحقاً (المرحلة 2، لم يُنفَّذ هنا):** ربط التطبيقين بهذه الدوال، تطبيق تغييرات السحب في SQLite المحلية، ربط تسجيل الدخول بـ Supabase Auth، والاحتفاظ الكامل بالعمل دون اتصال.

### 1.6 اختبارات آلية

في `supabase/tests/` اختبارات Node تعمل على **PostgreSQL 16 حقيقي** داخل WASM (PGlite)، تحاكي `auth.uid()` و`storage.foldername` كما في Supabase، وتُطبِّق ملفات migration الفعلية بالترتيب.

```bash
cd supabase/tests
npm ci
npm test
```

| الملف | ما يثبته |
|---|---|
| `schema.test.mjs` | تطبيق كل الترحيلات، وجود الجداول وRLS والسياسات، Bucket خاص بحد 15MB، منع anon، عدم رؤية غير العضو لأي بيانات، دقة حساب الفواتير (مطابقة لخادم Node.js) |
| `tenant-isolation.test.mjs` | شركتان: لا قراءة ولا تعديل ولا حذف متقاطع، رفض الإدراج باسم الشركة الأخرى، حماية الشركات والأعضاء والدعوات والتدقيق والمستندات والتنبيهات والمزامنة |
| `rbac.test.mjs` | أدوار LECTEUR/GESTIONNAIRE/ADMIN/PROPRIÉTAIRE، الدعوات الصحيحة والخاطئة والمنتهية والملغاة والمكررة، حماية آخر مالك، فقدان الوصول بعد الإزالة، منع الكتابة المباشرة على الجداول الحساسة |
| `sync.test.mjs` | الرفع، التكرار، التعارض، إعادة حساب الفاتورة، رفض المدخلات الخاطئة، أسماء الوحدات الفرنسية، الحذف والاستعادة، السحب التدريجي مع تقسيم الصفحات دون فقدان أو تكرار، عزل السحب، الأجهزة والموافقة والت revocation |
| `storage.test.mjs` | رفع وقراءة وحذف حسب الشركة والدور، رفض المسارات الخاطئة والـ Bucket الآخر، تسجيل المستندات والتحقق من SHA-256 والمسار والحجم |
| `pairing.test.mjs` | رمز QR: صلاحية 5 دقائق، استخدام واحد، انتهاء وإلغاء، الدور الممنوح، منع أنون، عزل الرموز والأجهزة بين الشركات |

---

## 2. ما يجب عليك فعله: إنشاء مشروع Supabase Free تجريبي

1. أنشئ حساباً على <https://supabase.com> ثم **New project** واختر الخطة **Free**.
2. اختر اسماً للمشروع (مثلاً `company-guard-trial`)، وكلمة مرور قوية لقاعدة البيانات (احفظها في مدير كلمات المرور، **لا تضعها في GitHub**)، ومنطقة قريبة (مثل Frankfurt أو Paris إن كانت متاحة).
3. بعد انتهاء التهيئة، من **Project Settings → API** يمكنك رؤية:
   - `Project URL` (عام، سيُدمج لاحقاً في التطبيقات).
   - `anon public key` (عام، محمي بـ RLS، سيُدمج لاحقاً).
   - `service_role key`: **سرّي، لا يدخل التطبيق ولا GitHub أبداً.**
4. طبّق الترحيلات بإحدى الطريقتين:

   **الطريقة أ — Supabase CLI (مفضلة):**
   ```bash
   npm install -g supabase
   supabase login
   supabase link --project-ref <PROJECT_REF>
   supabase db push
   ```
   (`PROJECT_REF` موجود في عنوان المشروع أو في Settings → General.)

   **الطريقة ب — SQL Editor:**
   افتح **SQL Editor** في لوحة Supabase ونفّذ الملفات الخمسة بالترتيب الرقمي:
   `20261221000100` ثم `00200` ثم `00300` ثم `00400` ثم `00500`.

5. في **Authentication → Providers → Email**: أبقِ Email مفعّلاً. للتجربة يمكن إيقاف تأكيد البريد (Confirm email = off) لتسهيل إنشاء حسابات اختبار. لا تُدخل بيانات حقيقية.
6. تحقق سريعاً: أنشئ مستخدمَي اختبار ببريدين مختلفين، ثم نفّذ استعلاماً في SQL Editor للتأكد من أن RLS مفعّلة على الجداول (الاختبارات الآلية هنا غطّت هذا على PostgreSQL 16 محلي، لكن يجب تأكيده على المشروع المستضاف أيضاً).
7. **تنبيهات الخطة المجانية**: المشروع يتوقف بعد أسبوع بلا نشاط، لا توجد نسخ احتياطية تلقائية، والحد 500MB لقاعدة البيانات و1GB للملفات. هذا المشروع للتطوير والاختبار فقط.
8. عند انتهاء التجربة: احذف المشروع من لوحة Supabase (Settings → General → Delete project) أو أعد تهيئته.

**إن أردت أن أتصل بالمشروع في المرحلة القادمة:** احفظ `SUPABASE_URL` و`SUPABASE_ANON_KEY` فقط في إعدادات الأسرار الخاصة بالمشروع (Settings → Project settings → Secrets)، ولا ترسلهما في المحادثة. لا نحتاج `service_role` في هذه المرحلة.

---

## 3. الحالة والحدود الحالية

- ✅ تم: البنية، الترحيلات، الأدوار، RLS، Storage، RPC المزامنة، 17 اختباراً آلياً ناجحاً على PostgreSQL 16.
- ✅ لم يتغيّر: خادم Node.js الحالي، SQLite المحلية، تطبيقات Windows وAndroid، `main`.
- ✅ لم تُرحَّل بيانات مستخدمين.
- ⏳ لم يُنفَّذ بعد: ربط التطبيقين بـ Supabase Auth وبالدوال الجديدة، إرسال رسائل الدعوات بالبريد (Edge Function)، اختبار الترحيلات على مشروع Supabase المستضاف، اختبار الأداء على N100/4GB.
- الاختبارات جرت على PostgreSQL 16 داخل WASM (PGlite) وليس على مشروع Supabase المستضاف. الفروق المتوقعة بسيطة (إصدار PostgreSQL وإعدادات Storage)، ويجب تأكيدها عند إنشاء المشروع التجريبي.
