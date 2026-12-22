using System.Globalization;
using System.IO;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.Services;
using Microsoft.Win32;

namespace CompanyGuard.Desktop.Views;

/// <summary>
/// Bibliothèque unifiée de formulaires modaux intelligents et fiches détaillées WPF
/// alignée sur le système de design « REVÊTEMENT » et la parité Android.
/// </summary>
internal static class FormDialogs
{
    private static readonly Regex EmailRegex = new(@"^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$", RegexOptions.Compiled);
    private static readonly Regex PhoneRegex = new(@"^[+]?[0-9\s().-]{7,20}$", RegexOptions.Compiled);
    private static readonly string[] InvoiceStatuses = ["BROUILLON", "EN ATTENTE", "PAYÉE", "EN RETARD", "ANNULÉE"];
    private static readonly string[] PaymentMethods = ["Virement bancaire", "Chèque", "Espèces", "Carte CIB / Edahabia", "Prélèvement"];

    private static Brush Res(string key) => (Brush)Application.Current.FindResource(key);

    private static bool IsValidEmail(string s) => string.IsNullOrWhiteSpace(s) || EmailRegex.IsMatch(s.Trim());
    private static bool IsValidPhone(string s) => string.IsNullOrWhiteSpace(s) || (PhoneRegex.IsMatch(s.Trim()) && s.Count(char.IsDigit) >= 8);
    private static bool TryParseDouble(string s, out double val) =>
        double.TryParse(s.Trim().Replace(" ", "").Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out val);
    private static bool TryParseDecimal(string s, out decimal val) =>
        decimal.TryParse(s.Trim().Replace(" ", "").Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out val);

    private static long? ToEpochMs(DateTime? dt) =>
        dt.HasValue ? new DateTimeOffset(DateTime.SpecifyKind(dt.Value.Date, DateTimeKind.Local)).ToUnixTimeMilliseconds() : null;

    private static DateTime? FromEpochMs(long? ms) =>
        ms is > 0 ? DateTimeOffset.FromUnixTimeMilliseconds(ms.Value).ToLocalTime().DateTime : null;

    // ====================== HÔTE DE FORMULAIRE MODALE ======================

    private sealed class SmartDialogHost : Window
    {
        public StackPanel Body { get; } = new();
        public Border ErrorBanner { get; }
        public TextBlock ErrorText { get; }
        public bool IsDirty { get; set; }
        public bool ConfirmedSave { get; private set; }
        public Func<string?>? ValidateAndBuild { get; set; }

        public SmartDialogHost(Window? owner, string title, string subtitle, string saveLabel = "Enregistrer", bool isReadOnly = false, double width = 660)
        {
            Owner = owner;
            Title = $"{title} — REVÊTEMENT";
            Width = width;
            MaxHeight = Math.Max(520, SystemParameters.WorkArea.Height - 56);
            SizeToContent = SizeToContent.Height;
            WindowStartupLocation = owner is null ? WindowStartupLocation.CenterScreen : WindowStartupLocation.CenterOwner;
            ResizeMode = ResizeMode.CanResizeWithGrip;
            ShowInTaskbar = false;
            Background = Res("BgPrimary");
            Foreground = Res("TextPrimary");

            var root = new DockPanel();

            // En-tête
            var header = new Border
            {
                Background = Res("BgSidebar"),
                BorderBrush = Res("BorderSubtle"),
                BorderThickness = new Thickness(0, 0, 0, 1),
                Padding = new Thickness(24, 18, 24, 16)
            };
            var hStack = new StackPanel();
            hStack.Children.Add(new TextBlock { Text = isReadOnly ? "FICHE DÉTAIL" : "FORMULAIRE", FontSize = 10.5, FontWeight = FontWeights.Bold, Foreground = Res("SidebarTextMuted"), Margin = new Thickness(0, 0, 0, 4) });
            hStack.Children.Add(new TextBlock { Text = title, FontSize = 19, FontWeight = FontWeights.Bold, Foreground = Res("TextPrimary"), TextWrapping = TextWrapping.Wrap });
            if (!string.IsNullOrWhiteSpace(subtitle))
                hStack.Children.Add(new TextBlock { Text = subtitle, FontSize = 12, Foreground = Res("SidebarTextMuted"), Margin = new Thickness(0, 4, 0, 0), TextWrapping = TextWrapping.Wrap });
            header.Child = hStack;
            DockPanel.SetDock(header, Dock.Top);
            root.Children.Add(header);

            // Barre de boutons bas
            var footer = new Border
            {
                Background = Res("BgSidebar"),
                BorderBrush = Res("BorderSubtle"),
                BorderThickness = new Thickness(0, 1, 0, 0),
                Padding = new Thickness(24, 14, 24, 14)
            };
            var btnPanel = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
            var cancelBtn = CreateButton(isReadOnly ? "Fermer" : "Annuler", isPrimary: false);
            cancelBtn.IsCancel = true;
            cancelBtn.Margin = new Thickness(0, 0, isReadOnly ? 0 : 10, 0);
            cancelBtn.Click += (_, _) => Close();
            btnPanel.Children.Add(cancelBtn);

            if (!isReadOnly)
            {
                var saveBtn = CreateButton(saveLabel, isPrimary: true);
                saveBtn.IsDefault = true;
                saveBtn.Click += (_, _) =>
                {
                    var err = ValidateAndBuild?.Invoke();
                    if (!string.IsNullOrWhiteSpace(err))
                    {
                        ShowError(err);
                        return;
                    }
                    ConfirmedSave = true;
                    IsDirty = false;
                    DialogResult = true;
                    Close();
                };
                btnPanel.Children.Add(saveBtn);
            }
            footer.Child = btnPanel;
            DockPanel.SetDock(footer, Dock.Bottom);
            root.Children.Add(footer);

            // Bannière d'erreur inline
            ErrorText = new TextBlock { Foreground = Res("AccentDanger"), FontSize = 12.5, TextWrapping = TextWrapping.Wrap, FontWeight = FontWeights.SemiBold };
            ErrorBanner = new Border
            {
                Background = Res("AccentDangerContainer"),
                BorderBrush = Res("AccentDanger"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(12, 9, 12, 9),
                Margin = new Thickness(20, 14, 20, 0),
                Visibility = Visibility.Collapsed,
                Child = ErrorText
            };
            DockPanel.SetDock(ErrorBanner, Dock.Top);
            root.Children.Add(ErrorBanner);

            // Corps défilant
            Body.Margin = new Thickness(20, 14, 20, 16);
            var scroll = new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Content = Body
            };
            root.Children.Add(scroll);
            Content = root;

            Closing += (_, e) =>
            {
                if (!isReadOnly && IsDirty && !ConfirmedSave)
                {
                    var choice = MessageBox.Show(
                        this,
                        "Des modifications non enregistrées seront perdues.\nVoulez-vous vraiment fermer ce formulaire ?",
                        "Modifications non enregistrées",
                        MessageBoxButton.YesNo,
                        MessageBoxImage.Warning,
                        MessageBoxResult.No
                    );
                    if (choice != MessageBoxResult.Yes)
                        e.Cancel = true;
                }
            };
        }

        public void ShowError(string message)
        {
            ErrorText.Text = message;
            ErrorBanner.Visibility = Visibility.Visible;
        }

        public void ClearError()
        {
            ErrorText.Text = "";
            ErrorBanner.Visibility = Visibility.Collapsed;
        }

        public StackPanel AddSection(string title)
        {
            var card = new Border
            {
                Background = Res("BgSurface"),
                BorderBrush = Res("BorderSubtle"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(18, 16, 18, 12),
                Margin = new Thickness(0, 0, 0, 14)
            };
            var stack = new StackPanel();
            stack.Children.Add(new TextBlock
            {
                Text = title.ToUpperInvariant(),
                FontSize = 10.5,
                FontWeight = FontWeights.Bold,
                Foreground = Res("TextMuted"),
                Margin = new Thickness(0, 0, 0, 12)
            });
            card.Child = stack;
            Body.Children.Add(card);
            return stack;
        }

        public TextBox AddTextField(Panel parent, string label, string value = "", bool required = false, string helper = "", bool multiline = false)
        {
            AddFieldLabel(parent, label, required);
            var box = new TextBox
            {
                Text = value,
                Background = Res("BgSurfaceAlt"),
                Foreground = Res("TextPrimary"),
                BorderBrush = Res("BorderSubtle"),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(11, 9, 11, 9),
                Margin = new Thickness(0, 3, 0, string.IsNullOrEmpty(helper) ? 10 : 2),
                AcceptsReturn = multiline,
                TextWrapping = multiline ? TextWrapping.Wrap : TextWrapping.NoWrap,
                VerticalScrollBarVisibility = multiline ? ScrollBarVisibility.Auto : ScrollBarVisibility.Hidden,
                VerticalContentAlignment = multiline ? VerticalAlignment.Top : VerticalAlignment.Center,
                MinHeight = multiline ? 96 : 38,
                ToolTip = string.IsNullOrEmpty(helper) ? label : helper
            };
            box.TextChanged += (_, _) => { IsDirty = true; ClearError(); };
            parent.Children.Add(box);
            if (!string.IsNullOrEmpty(helper))
                parent.Children.Add(new TextBlock { Text = helper, FontSize = 11, Foreground = Res("TextMuted"), Margin = new Thickness(0, 0, 0, 10) });
            return box;
        }

        public ComboBox AddComboField(Panel parent, string label, IEnumerable<string> options, string selected, bool required = false, bool editable = false)
        {
            AddFieldLabel(parent, label, required);
            var cb = new ComboBox
            {
                IsEditable = editable,
                Background = Res("BgSurfaceAlt"),
                Foreground = Res("TextPrimary"),
                BorderBrush = Res("BorderSubtle"),
                Padding = new Thickness(9, 7, 9, 7),
                Margin = new Thickness(0, 3, 0, 10),
                MinHeight = 38
            };
            foreach (var opt in options) cb.Items.Add(opt);
            if (editable)
                cb.Text = selected;
            else
            {
                var idx = -1;
                for (var i = 0; i < cb.Items.Count; i++)
                    if (string.Equals(cb.Items[i]?.ToString(), selected, StringComparison.OrdinalIgnoreCase)) { idx = i; break; }
                cb.SelectedIndex = idx >= 0 ? idx : (cb.Items.Count > 0 ? 0 : -1);
            }
            cb.SelectionChanged += (_, _) => { IsDirty = true; ClearError(); };
            cb.AddHandler(System.Windows.Controls.Primitives.TextBoxBase.TextChangedEvent, new TextChangedEventHandler((_, _) => { IsDirty = true; ClearError(); }));
            parent.Children.Add(cb);
            return cb;
        }

        public DatePicker AddDateField(Panel parent, string label, DateTime? value, string helper = "")
        {
            AddFieldLabel(parent, label, false);
            var dp = new DatePicker
            {
                SelectedDate = value,
                Margin = new Thickness(0, 3, 0, string.IsNullOrEmpty(helper) ? 10 : 2),
                MinHeight = 38
            };
            dp.SelectedDateChanged += (_, _) => { IsDirty = true; ClearError(); };
            parent.Children.Add(dp);
            if (!string.IsNullOrEmpty(helper))
                parent.Children.Add(new TextBlock { Text = helper, FontSize = 11, Foreground = Res("TextMuted"), Margin = new Thickness(0, 0, 0, 10) });
            return dp;
        }

        public CheckBox AddCheckField(Panel parent, string label, bool isChecked)
        {
            var chk = new CheckBox
            {
                Content = label,
                IsChecked = isChecked,
                Foreground = Res("TextPrimary"),
                Margin = new Thickness(0, 4, 0, 10)
            };
            chk.Checked += (_, _) => IsDirty = true;
            chk.Unchecked += (_, _) => IsDirty = true;
            parent.Children.Add(chk);
            return chk;
        }

        public Grid AddTwoColumns(Panel parent)
        {
            var g = new Grid();
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            parent.Children.Add(g);
            return g;
        }

        public static void PutInCol(Grid grid, FrameworkElement el, int col)
        {
            Grid.SetColumn(el, col == 0 ? 0 : 2);
            grid.Children.Add(el);
        }

        public void AddDetailRow(Panel parent, string label, string value)
        {
            var g = new Grid { Margin = new Thickness(0, 0, 0, 8) };
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(175) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var lbl = new TextBlock { Text = label, Foreground = Res("TextMuted"), FontSize = 12.5 };
            var val = new TextBlock { Text = string.IsNullOrWhiteSpace(value) ? "—" : value, Foreground = Res("TextPrimary"), FontSize = 12.5, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap };
            Grid.SetColumn(lbl, 0);
            Grid.SetColumn(val, 1);
            g.Children.Add(lbl);
            g.Children.Add(val);
            parent.Children.Add(g);
        }

        private static void AddFieldLabel(Panel parent, string label, bool required)
        {
            var sp = new StackPanel { Orientation = Orientation.Horizontal };
            sp.Children.Add(new TextBlock { Text = label, FontSize = 12, FontWeight = FontWeights.SemiBold, Foreground = Res("TextPrimary") });
            if (required)
                sp.Children.Add(new TextBlock { Text = " *", FontSize = 12, FontWeight = FontWeights.Bold, Foreground = Res("AccentDanger") });
            parent.Children.Add(sp);
        }

        public static Button CreateButton(string text, bool isPrimary)
        {
            var b = new Button
            {
                Content = text,
                Padding = new Thickness(16, 8, 16, 8),
                Cursor = System.Windows.Input.Cursors.Hand,
                FontWeight = isPrimary ? FontWeights.SemiBold : FontWeights.Normal,
                Background = isPrimary ? Res("AccentBlue") : Res("BgSurfaceAlt"),
                Foreground = isPrimary ? Brushes.White : Res("TextPrimary"),
                BorderBrush = isPrimary ? Res("AccentBlue") : Res("BorderSubtle"),
                BorderThickness = new Thickness(1),
                MinHeight = 36,
                MinWidth = 96,
                Style = (Style)Application.Current.FindResource(isPrimary ? "PrimaryButton" : "SecondaryButton")
            };
            return b;
        }
    }

    // ====================== 1. EMPLOYÉS ======================

    public static EmployeeEntity? ShowEmployeeDialog(Window owner, EmployeeEntity? existing)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(
            owner,
            isNew ? "Nouvel employé" : "Modifier la fiche employé",
            isNew ? "Renseignez l'identité, le poste et les coordonnées." : existing!.FullName,
            isNew ? "Créer l'employé" : "Enregistrer"
        );

        var secId = dlg.AddSection("Identité & coordonnées");
        var txtName = dlg.AddTextField(secId, "Nom complet", existing?.FullName ?? "", required: true, helper: "Prénom et nom de famille");
        var row1 = dlg.AddTwoColumns(secId);
        var pPhone = new StackPanel();
        var txtPhone = dlg.AddTextField(pPhone, "Téléphone", existing?.Phone ?? "", helper: "Ex. +213 550 12 34 56");
        var pEmail = new StackPanel();
        var txtEmail = dlg.AddTextField(pEmail, "Adresse e-mail", existing?.Email ?? "", helper: "prenom.nom@entreprise.dz");
        SmartDialogHost.PutInCol(row1, pPhone, 0);
        SmartDialogHost.PutInCol(row1, pEmail, 1);

        var secJob = dlg.AddSection("Affectation professionnelle");
        var row2 = dlg.AddTwoColumns(secJob);
        var pJob = new StackPanel();
        var txtJob = dlg.AddTextField(pJob, "Poste / Fonction", existing?.JobTitle ?? "", required: true);
        var pDept = new StackPanel();
        var cbDept = dlg.AddComboField(pDept, "Département", ["Direction", "Opérations", "Sécurité", "Finance", "RH", "Logistique", "Technique", "Commercial"], existing?.Department ?? "Opérations", editable: true);
        SmartDialogHost.PutInCol(row2, pJob, 0);
        SmartDialogHost.PutInCol(row2, pDept, 1);

        var row3 = dlg.AddTwoColumns(secJob);
        var pCtr = new StackPanel();
        var cbCtr = dlg.AddComboField(pCtr, "Type de contrat", ["CDI", "CDD", "Stage", "Prestation", "Consultant"], existing?.ContractType ?? "CDI");
        var pSt = new StackPanel();
        var cbSt = dlg.AddComboField(pSt, "Statut", ["ACTIF", "EN CONGÉ", "SUSPENDU", "SORTI"], existing?.Status ?? "ACTIF");
        SmartDialogHost.PutInCol(row3, pCtr, 0);
        SmartDialogHost.PutInCol(row3, pSt, 1);

        var secNotes = dlg.AddSection("Échéance & notes");
        var dpExpiry = dlg.AddDateField(secNotes, "Expiration pièce / habilitation", FromEpochMs(existing?.DocumentExpiryAt), "Alerte automatique 30 jours avant expiration.");
        var txtNotes = dlg.AddTextField(secNotes, "Notes internes", existing?.Notes ?? "", multiline: true);

        EmployeeEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtName.Text)) return "Le nom complet de l'employé est obligatoire.";
            if (string.IsNullOrWhiteSpace(txtJob.Text)) return "Le poste / fonction est obligatoire.";
            if (!IsValidPhone(txtPhone.Text)) return "Numéro de téléphone invalide (8 chiffres minimum).";
            if (!IsValidEmail(txtEmail.Text)) return "Adresse e-mail invalide.";

            result = (existing ?? new EmployeeEntity(Formatters.NewUuid(), "", "", "")) with
            {
                FullName = txtName.Text.Trim(),
                JobTitle = txtJob.Text.Trim(),
                Department = string.IsNullOrWhiteSpace(cbDept.Text) ? "Opérations" : cbDept.Text.Trim(),
                Phone = txtPhone.Text.Trim(),
                Email = txtEmail.Text.Trim(),
                ContractType = cbCtr.SelectedItem?.ToString() ?? "CDI",
                Status = cbSt.SelectedItem?.ToString() ?? "ACTIF",
                DocumentExpiryAt = ToEpochMs(dpExpiry.SelectedDate),
                Notes = txtNotes.Text.Trim()
            };
            return null;
        };

        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowEmployeeDetail(Window owner, EmployeeEntity emp, IEnumerable<TaskEntity> tasks)
    {
        var dlg = new SmartDialogHost(owner, emp.FullName, $"{emp.JobTitle} • {emp.Department}", isReadOnly: true);
        var sec1 = dlg.AddSection("Coordonnées & statut");
        dlg.AddDetailRow(sec1, "Statut", emp.Status);
        dlg.AddDetailRow(sec1, "Type de contrat", emp.ContractType);
        dlg.AddDetailRow(sec1, "Téléphone", emp.Phone);
        dlg.AddDetailRow(sec1, "E-mail", emp.Email);
        dlg.AddDetailRow(sec1, "Expiration document", Formatters.FormatDate(emp.DocumentExpiryAt));

        var assigned = tasks.Where(t => t.AssigneeName.Equals(emp.FullName, StringComparison.OrdinalIgnoreCase)).ToList();
        var sec2 = dlg.AddSection($"Tâches assignées ({assigned.Count})");
        if (assigned.Count == 0)
            sec2.Children.Add(new TextBlock { Text = "Aucune tâche assignée.", Foreground = Res("TextMuted"), FontSize = 12, Margin = new Thickness(0, 0, 0, 6) });
        else
            foreach (var t in assigned.Take(10))
                dlg.AddDetailRow(sec2, t.Status, $"{t.Title} ({t.Priority})");

        if (!string.IsNullOrWhiteSpace(emp.Notes))
        {
            var sec3 = dlg.AddSection("Notes internes");
            sec3.Children.Add(new TextBlock { Text = emp.Notes, TextWrapping = TextWrapping.Wrap, FontSize = 12.5, Margin = new Thickness(0, 0, 0, 6) });
        }
        dlg.ShowDialog();
    }

    // ====================== 2. VÉHICULES ======================

    public static VehicleEntity? ShowVehicleDialog(Window owner, VehicleEntity? existing, IEnumerable<string> employeeNames)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouveau véhicule" : "Modifier le véhicule", isNew ? "Enregistrez la fiche technique et les échéances légales." : $"{existing!.Brand} {existing.Model} ({existing.RegistrationNumber})", isNew ? "Enregistrer le véhicule" : "Enregistrer");

        var sec1 = dlg.AddSection("Identification");
        var row1 = dlg.AddTwoColumns(sec1);
        var pReg = new StackPanel();
        var txtReg = dlg.AddTextField(pReg, "Immatriculation", existing?.RegistrationNumber ?? "", required: true, helper: "Ex. 00123-124-16");
        var pYear = new StackPanel();
        var txtYear = dlg.AddTextField(pYear, "Année", (existing?.Year ?? DateTime.Now.Year).ToString(CultureInfo.InvariantCulture));
        SmartDialogHost.PutInCol(row1, pReg, 0);
        SmartDialogHost.PutInCol(row1, pYear, 1);

        var row2 = dlg.AddTwoColumns(sec1);
        var pBrand = new StackPanel();
        var txtBrand = dlg.AddTextField(pBrand, "Marque", existing?.Brand ?? "", required: true);
        var pModel = new StackPanel();
        var txtModel = dlg.AddTextField(pModel, "Modèle", existing?.Model ?? "", required: true);
        SmartDialogHost.PutInCol(row2, pBrand, 0);
        SmartDialogHost.PutInCol(row2, pModel, 1);

        var sec2 = dlg.AddSection("Exploitation & affectation");
        var row3 = dlg.AddTwoColumns(sec2);
        var pKm = new StackPanel();
        var txtKm = dlg.AddTextField(pKm, "Kilométrage (km)", (existing?.MileageKm ?? 0).ToString(CultureInfo.InvariantCulture));
        var pExp = new StackPanel();
        var txtExp = dlg.AddTextField(pExp, "Dépenses cumulées (DA)", (existing?.TotalExpenses ?? 0).ToString("0.##", CultureInfo.InvariantCulture));
        SmartDialogHost.PutInCol(row3, pKm, 0);
        SmartDialogHost.PutInCol(row3, pExp, 1);

        var row4 = dlg.AddTwoColumns(sec2);
        var pEmp = new StackPanel();
        var cbEmp = dlg.AddComboField(pEmp, "Conducteur affecté", new[] { "" }.Concat(employeeNames), existing?.AssignedEmployee ?? "", editable: true);
        var pSt = new StackPanel();
        var cbSt = dlg.AddComboField(pSt, "Statut", ["OPÉRATIONNEL", "EN MAINTENANCE", "IMMOBILISÉ", "HORS SERVICE"], existing?.Status ?? "OPÉRATIONNEL");
        SmartDialogHost.PutInCol(row4, pEmp, 0);
        SmartDialogHost.PutInCol(row4, pSt, 1);

        var sec3 = dlg.AddSection("Échéances & notes");
        var row5 = dlg.AddTwoColumns(sec3);
        var pIns = new StackPanel();
        var dpIns = dlg.AddDateField(pIns, "Expiration assurance", FromEpochMs(existing?.InsuranceExpiryAt));
        var pCt = new StackPanel();
        var dpCt = dlg.AddDateField(pCt, "Contrôle technique", FromEpochMs(existing?.InspectionExpiryAt));
        SmartDialogHost.PutInCol(row5, pIns, 0);
        SmartDialogHost.PutInCol(row5, pCt, 1);
        var dpMnt = dlg.AddDateField(sec3, "Prochaine maintenance", FromEpochMs(existing?.NextMaintenanceAt));
        var txtNotes = dlg.AddTextField(sec3, "Notes / remarques", existing?.Notes ?? "", multiline: true);

        VehicleEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtReg.Text)) return "L'immatriculation est obligatoire.";
            if (string.IsNullOrWhiteSpace(txtBrand.Text)) return "La marque est obligatoire.";
            if (string.IsNullOrWhiteSpace(txtModel.Text)) return "Le modèle est obligatoire.";
            if (!int.TryParse(txtYear.Text.Trim(), out var yr) || yr < 1950 || yr > 2035) return "Année invalide (1950 à 2035).";
            if (!int.TryParse(txtKm.Text.Trim().Replace(" ", ""), out var km) || km < 0) return "Kilométrage invalide (entier positif).";
            if (!TryParseDouble(txtExp.Text, out var exp) || exp < 0) return "Dépenses cumulées invalides.";

            result = (existing ?? new VehicleEntity(Formatters.NewUuid(), "", "", "", "")) with
            {
                RegistrationNumber = txtReg.Text.Trim().ToUpperInvariant(),
                Brand = txtBrand.Text.Trim(),
                Model = txtModel.Text.Trim(),
                Year = yr,
                MileageKm = km,
                TotalExpenses = exp,
                AssignedEmployee = cbEmp.Text.Trim(),
                Status = cbSt.SelectedItem?.ToString() ?? "OPÉRATIONNEL",
                InsuranceExpiryAt = ToEpochMs(dpIns.SelectedDate),
                InspectionExpiryAt = ToEpochMs(dpCt.SelectedDate),
                NextMaintenanceAt = ToEpochMs(dpMnt.SelectedDate),
                Notes = txtNotes.Text.Trim()
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowVehicleDetail(Window owner, VehicleEntity v)
    {
        var dlg = new SmartDialogHost(owner, $"{v.Brand} {v.Model}", v.RegistrationNumber, isReadOnly: true);
        var s1 = dlg.AddSection("Fiche technique");
        dlg.AddDetailRow(s1, "Immatriculation", v.RegistrationNumber);
        dlg.AddDetailRow(s1, "Année", v.Year.ToString(CultureInfo.InvariantCulture));
        dlg.AddDetailRow(s1, "Kilométrage", $"{v.MileageKm:N0} km");
        dlg.AddDetailRow(s1, "Conducteur", v.AssignedEmployee);
        dlg.AddDetailRow(s1, "Statut", v.Status);
        dlg.AddDetailRow(s1, "Dépenses cumulées", Formatters.FormatCurrency(v.TotalExpenses, "DZD"));
        var s2 = dlg.AddSection("Échéances");
        dlg.AddDetailRow(s2, "Assurance", Formatters.FormatDate(v.InsuranceExpiryAt));
        dlg.AddDetailRow(s2, "Contrôle technique", Formatters.FormatDate(v.InspectionExpiryAt));
        dlg.AddDetailRow(s2, "Maintenance", Formatters.FormatDate(v.NextMaintenanceAt));
        if (!string.IsNullOrWhiteSpace(v.Notes))
        {
            var s3 = dlg.AddSection("Notes");
            s3.Children.Add(new TextBlock { Text = v.Notes, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        }
        dlg.ShowDialog();
    }

    // ====================== 3. ÉQUIPEMENTS ======================

    public static EquipmentEntity? ShowEquipmentDialog(Window owner, EquipmentEntity? existing, IEnumerable<string> employeeNames)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouvel équipement" : "Modifier l'équipement", isNew ? "Ajoutez une machine, un outil ou un matériel." : existing!.Name, isNew ? "Ajouter" : "Enregistrer");

        var s1 = dlg.AddSection("Identification");
        var txtName = dlg.AddTextField(s1, "Nom de l'équipement", existing?.Name ?? "", required: true);
        var row1 = dlg.AddTwoColumns(s1);
        var pCat = new StackPanel();
        var cbCat = dlg.AddComboField(pCat, "Catégorie", ["Atelier", "Énergie", "Sécurité", "Informatique", "Bureautique", "Chantier", "Général"], existing?.Category ?? "Atelier", editable: true);
        var pSer = new StackPanel();
        var txtSer = dlg.AddTextField(pSer, "N° de série / Référence", existing?.SerialNumber ?? "");
        SmartDialogHost.PutInCol(row1, pCat, 0);
        SmartDialogHost.PutInCol(row1, pSer, 1);

        var s2 = dlg.AddSection("Affectation & état");
        var row2 = dlg.AddTwoColumns(s2);
        var pLoc = new StackPanel();
        var txtLoc = dlg.AddTextField(pLoc, "Site / Emplacement", existing?.Location ?? "");
        var pEmp = new StackPanel();
        var cbEmp = dlg.AddComboField(pEmp, "Responsable", new[] { "" }.Concat(employeeNames), existing?.AssignedEmployee ?? "", editable: true);
        SmartDialogHost.PutInCol(row2, pLoc, 0);
        SmartDialogHost.PutInCol(row2, pEmp, 1);
        var cbCond = dlg.AddComboField(s2, "État", ["BON ÉTAT", "À RÉVISER", "EN PANNE", "HORS SERVICE"], existing?.ConditionStatus ?? "BON ÉTAT");
        var dpMnt = dlg.AddDateField(s2, "Prochaine révision", FromEpochMs(existing?.NextMaintenanceAt));
        var txtNotes = dlg.AddTextField(s2, "Notes", existing?.Notes ?? "", multiline: true);

        EquipmentEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtName.Text)) return "Le nom de l'équipement est obligatoire.";
            result = (existing ?? new EquipmentEntity(Formatters.NewUuid(), "", "")) with
            {
                Name = txtName.Text.Trim(),
                Category = string.IsNullOrWhiteSpace(cbCat.Text) ? "Général" : cbCat.Text.Trim(),
                SerialNumber = txtSer.Text.Trim(),
                Location = txtLoc.Text.Trim(),
                AssignedEmployee = cbEmp.Text.Trim(),
                ConditionStatus = cbCond.SelectedItem?.ToString() ?? "BON ÉTAT",
                NextMaintenanceAt = ToEpochMs(dpMnt.SelectedDate),
                Notes = txtNotes.Text.Trim()
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowEquipmentDetail(Window owner, EquipmentEntity eq)
    {
        var dlg = new SmartDialogHost(owner, eq.Name, eq.Category, isReadOnly: true);
        var s = dlg.AddSection("Détails de l'équipement");
        dlg.AddDetailRow(s, "Catégorie", eq.Category);
        dlg.AddDetailRow(s, "N° de série", eq.SerialNumber);
        dlg.AddDetailRow(s, "Site", eq.Location);
        dlg.AddDetailRow(s, "Responsable", eq.AssignedEmployee);
        dlg.AddDetailRow(s, "État", eq.ConditionStatus);
        dlg.AddDetailRow(s, "Prochaine révision", Formatters.FormatDate(eq.NextMaintenanceAt));
        if (!string.IsNullOrWhiteSpace(eq.Notes))
        {
            var s2 = dlg.AddSection("Notes");
            s2.Children.Add(new TextBlock { Text = eq.Notes, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        }
        dlg.ShowDialog();
    }

    // ====================== 4. CONTRATS ======================

    public static ContractEntity? ShowContractDialog(Window owner, ContractEntity? existing)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouveau contrat" : "Modifier le contrat", isNew ? "Définissez les parties, les dates et le montant." : existing!.Title, isNew ? "Créer le contrat" : "Enregistrer");

        var s1 = dlg.AddSection("Objet & partie");
        var txtTitle = dlg.AddTextField(s1, "Intitulé du contrat", existing?.Title ?? "", required: true);
        var row1 = dlg.AddTwoColumns(s1);
        var pParty = new StackPanel();
        var txtParty = dlg.AddTextField(pParty, "Client / Fournisseur", existing?.PartyName ?? "", required: true);
        var pType = new StackPanel();
        var cbType = dlg.AddComboField(pType, "Type", ["CLIENT", "FOURNISSEUR", "PRESTATAIRE", "BAIL", "PARTENARIAT"], existing?.ContractType ?? "CLIENT");
        SmartDialogHost.PutInCol(row1, pParty, 0);
        SmartDialogHost.PutInCol(row1, pType, 1);

        var s2 = dlg.AddSection("Période & conditions financières");
        var row2 = dlg.AddTwoColumns(s2);
        var pStart = new StackPanel();
        var dpStart = dlg.AddDateField(pStart, "Date de début", FromEpochMs(existing?.StartDateAt) ?? DateTime.Today);
        var pEnd = new StackPanel();
        var dpEnd = dlg.AddDateField(pEnd, "Date de fin", FromEpochMs(existing?.EndDateAt) ?? DateTime.Today.AddYears(1));
        SmartDialogHost.PutInCol(row2, pStart, 0);
        SmartDialogHost.PutInCol(row2, pEnd, 1);

        var row3 = dlg.AddTwoColumns(s2);
        var pVal = new StackPanel();
        var txtVal = dlg.AddTextField(pVal, "Montant (DA)", (existing?.ValueAmount ?? 0).ToString("0.##", CultureInfo.InvariantCulture));
        var pSt = new StackPanel();
        var cbSt = dlg.AddComboField(pSt, "Statut", ["ACTIF", "EN NÉGOCIATION", "EXPIRÉ", "RÉSILIÉ"], existing?.Status ?? "ACTIF");
        SmartDialogHost.PutInCol(row3, pVal, 0);
        SmartDialogHost.PutInCol(row3, pSt, 1);
        var chkRenew = dlg.AddCheckField(s2, "Renouvellement automatique (alerte avant échéance)", existing?.AutoRenew ?? false);
        var txtNotes = dlg.AddTextField(s2, "Clauses & notes", existing?.Notes ?? "", multiline: true);

        ContractEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtTitle.Text)) return "L'intitulé du contrat est obligatoire.";
            if (string.IsNullOrWhiteSpace(txtParty.Text)) return "Le client / fournisseur est obligatoire.";
            if (!TryParseDouble(txtVal.Text, out var val) || val < 0) return "Le montant du contrat doit être positif ou nul.";
            var startMs = ToEpochMs(dpStart.SelectedDate) ?? Formatters.NowMs();
            var endMs = ToEpochMs(dpEnd.SelectedDate);
            if (endMs.HasValue && endMs.Value < startMs) return "La date de fin ne peut pas précéder la date de début.";

            result = (existing ?? new ContractEntity(Formatters.NewUuid(), "", "", "")) with
            {
                Title = txtTitle.Text.Trim(),
                PartyName = txtParty.Text.Trim(),
                ContractType = cbType.SelectedItem?.ToString() ?? "CLIENT",
                StartDateAt = startMs,
                EndDateAt = endMs,
                AutoRenew = chkRenew.IsChecked == true,
                Status = cbSt.SelectedItem?.ToString() ?? "ACTIF",
                ValueAmount = val,
                Notes = txtNotes.Text.Trim()
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowContractDetail(Window owner, ContractEntity c)
    {
        var dlg = new SmartDialogHost(owner, c.Title, $"{c.ContractType} • {c.PartyName}", isReadOnly: true);
        var s = dlg.AddSection("Synthèse du contrat");
        dlg.AddDetailRow(s, "Partie", c.PartyName);
        dlg.AddDetailRow(s, "Type", c.ContractType);
        dlg.AddDetailRow(s, "Statut", c.Status);
        dlg.AddDetailRow(s, "Montant", Formatters.FormatCurrency(c.ValueAmount, "DZD"));
        dlg.AddDetailRow(s, "Date de début", Formatters.FormatDate(c.StartDateAt));
        dlg.AddDetailRow(s, "Date de fin", Formatters.FormatDate(c.EndDateAt));
        dlg.AddDetailRow(s, "Reconduction auto", c.AutoRenew ? "Oui" : "Non");
        if (!string.IsNullOrWhiteSpace(c.Notes))
        {
            var s2 = dlg.AddSection("Clauses & notes");
            s2.Children.Add(new TextBlock { Text = c.Notes, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        }
        dlg.ShowDialog();
    }

    // ====================== 5. DOCUMENTS ======================

    public static (string Title, string Category, string SourcePath)? ShowDocumentImportDialog(Window owner)
    {
        var dlg = new SmartDialogHost(owner, "Importer un document sécurisé", "Vérification octets magiques et empreinte SHA-256 à l'import.", "Importer");
        var s = dlg.AddSection("Métadonnées & fichier");
        var txtTitle = dlg.AddTextField(s, "Titre du document", "", required: true, helper: "Nom clair pour retrouver facilement le document.");
        var cbCat = dlg.AddComboField(s, "Catégorie", ["Administratif", "Contrat", "RH", "Véhicule", "Facture", "Certificat", "Sécurité", "Autre"], "Administratif", editable: true);

        var filePath = "";
        var lblFile = new TextBlock { Text = "Aucun fichier sélectionné.", Foreground = Res("TextMuted"), FontSize = 12, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 6, 0, 8) };
        var btnPick = SmartDialogHost.CreateButton("Parcourir…", isPrimary: false);
        btnPick.HorizontalAlignment = HorizontalAlignment.Left;
        btnPick.Click += (_, _) =>
        {
            var ofd = new OpenFileDialog
            {
                Title = "Sélectionner un document",
                Filter = "Documents autorisés|*.pdf;*.png;*.jpg;*.jpeg;*.docx;*.xlsx;*.txt;*.csv"
            };
            if (ofd.ShowDialog(dlg) == true)
            {
                filePath = ofd.FileName;
                lblFile.Text = $"Fichier sélectionné : {Path.GetFileName(filePath)}";
                lblFile.Foreground = Res("AccentSuccess");
                if (string.IsNullOrWhiteSpace(txtTitle.Text))
                    txtTitle.Text = Path.GetFileNameWithoutExtension(filePath);
                dlg.IsDirty = true;
                dlg.ClearError();
            }
        };
        s.Children.Add(btnPick);
        s.Children.Add(lblFile);

        (string, string, string)? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtTitle.Text)) return "Le titre du document est obligatoire.";
            if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath)) return "Veuillez sélectionner un fichier valide.";
            result = (txtTitle.Text.Trim(), string.IsNullOrWhiteSpace(cbCat.Text) ? "Administratif" : cbCat.Text.Trim(), filePath);
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowDocumentDetail(Window owner, DocAttachmentEntity doc)
    {
        var dlg = new SmartDialogHost(owner, doc.Title, $"{doc.FileType} • {Formatters.FormatFileSize(doc.SizeBytes)}", isReadOnly: true);
        var s = dlg.AddSection("Informations du document");
        dlg.AddDetailRow(s, "Fichier", doc.FileName);
        dlg.AddDetailRow(s, "Catégorie", doc.Category);
        dlg.AddDetailRow(s, "Type", doc.FileType);
        dlg.AddDetailRow(s, "Taille", Formatters.FormatFileSize(doc.SizeBytes));
        dlg.AddDetailRow(s, "Ajouté le", Formatters.FormatDateTime(doc.CreatedAt));
        dlg.AddDetailRow(s, "Empreinte SHA-256", doc.Sha256Hash);
        dlg.ShowDialog();
    }

    // ====================== 6. TÂCHES ======================

    public static TaskEntity? ShowTaskDialog(Window owner, TaskEntity? existing, IEnumerable<string> employeeNames)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouvelle tâche" : "Modifier la tâche", isNew ? "Planifiez une action et assignez un responsable." : existing!.Title, isNew ? "Créer la tâche" : "Enregistrer");

        var s1 = dlg.AddSection("Action & priorité");
        var txtTitle = dlg.AddTextField(s1, "Titre de la tâche", existing?.Title ?? "", required: true);
        var txtDesc = dlg.AddTextField(s1, "Description détaillée", existing?.Description ?? "", multiline: true);
        var row = dlg.AddTwoColumns(s1);
        var pPri = new StackPanel();
        var cbPri = dlg.AddComboField(pPri, "Priorité", ["HAUTE", "NORMALE", "BASSE"], existing?.Priority ?? "NORMALE");
        var pSt = new StackPanel();
        var cbSt = dlg.AddComboField(pSt, "Statut", ["À FAIRE", "EN COURS", "TERMINÉE"], existing?.Status ?? "À FAIRE");
        SmartDialogHost.PutInCol(row, pPri, 0);
        SmartDialogHost.PutInCol(row, pSt, 1);

        var s2 = dlg.AddSection("Responsable & échéance");
        var cbEmp = dlg.AddComboField(s2, "Assignée à", new[] { "" }.Concat(employeeNames), existing?.AssigneeName ?? "", editable: true);
        var dpDue = dlg.AddDateField(s2, "Date d'échéance", FromEpochMs(existing?.DueDateAt) ?? DateTime.Today.AddDays(7));

        TaskEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtTitle.Text)) return "Le titre de la tâche est obligatoire.";
            result = (existing ?? new TaskEntity(Formatters.NewUuid(), "", "")) with
            {
                Title = txtTitle.Text.Trim(),
                Description = txtDesc.Text.Trim(),
                Priority = cbPri.SelectedItem?.ToString() ?? "NORMALE",
                Status = cbSt.SelectedItem?.ToString() ?? "À FAIRE",
                AssigneeName = cbEmp.Text.Trim(),
                DueDateAt = ToEpochMs(dpDue.SelectedDate)
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowTaskDetail(Window owner, TaskEntity t)
    {
        var dlg = new SmartDialogHost(owner, t.Title, $"{t.Status} • Priorité {t.Priority}", isReadOnly: true);
        var s = dlg.AddSection("Détails");
        dlg.AddDetailRow(s, "Statut", t.Status);
        dlg.AddDetailRow(s, "Priorité", t.Priority);
        dlg.AddDetailRow(s, "Responsable", t.AssigneeName);
        dlg.AddDetailRow(s, "Échéance", Formatters.FormatDate(t.DueDateAt));
        if (!string.IsNullOrWhiteSpace(t.Description))
        {
            var s2 = dlg.AddSection("Description");
            s2.Children.Add(new TextBlock { Text = t.Description, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        }
        dlg.ShowDialog();
    }

    // ====================== 7. RENDEZ-VOUS ======================

    public static AppointmentEntity? ShowAppointmentDialog(Window owner, AppointmentEntity? existing, IEnumerable<string> employeeNames, string defaultAssignee = "")
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouveau rendez-vous" : "Modifier le rendez-vous", isNew ? "Planifiez un créneau précis avec lieu et participants." : existing!.Title, isNew ? "Planifier" : "Enregistrer");

        var currentDt = FromEpochMs(existing?.StartsAt) ?? DateTime.Now.Date.AddDays(1).AddHours(9);
        var s1 = dlg.AddSection("Objet & lieu");
        var txtTitle = dlg.AddTextField(s1, "Objet du rendez-vous", existing?.Title ?? "", required: true);
        var txtLoc = dlg.AddTextField(s1, "Lieu / Salle / Lien", existing?.Location ?? "");
        var cbEmp = dlg.AddComboField(s1, "Collaborateur / Contact", new[] { "" }.Concat(employeeNames), existing?.AssignedEmployee ?? defaultAssignee, editable: true);

        var s2 = dlg.AddSection("Date & horaire");
        var row = dlg.AddTwoColumns(s2);
        var pDate = new StackPanel();
        var dp = dlg.AddDateField(pDate, "Date", currentDt.Date);
        var pTime = new StackPanel();
        var timeOptions = Enumerable.Range(7, 15).SelectMany(h => new[] { $"{h:00}:00", $"{h:00}:30" }).ToList();
        var curTimeStr = $"{currentDt.Hour:00}:{(currentDt.Minute >= 30 ? 30 : 0):00}";
        var cbTime = dlg.AddComboField(pTime, "Heure", timeOptions, curTimeStr, editable: true);
        SmartDialogHost.PutInCol(row, pDate, 0);
        SmartDialogHost.PutInCol(row, pTime, 1);

        var row2 = dlg.AddTwoColumns(s2);
        var pDur = new StackPanel();
        var cbDur = dlg.AddComboField(pDur, "Durée (min)", ["15", "30", "45", "60", "90", "120", "180"], (existing?.DurationMinutes ?? 60).ToString(CultureInfo.InvariantCulture), editable: true);
        var pRec = new StackPanel();
        var cbRec = dlg.AddComboField(pRec, "Récurrence", ["AUCUNE", "QUOTIDIENNE", "HEBDOMADAIRE", "MENSUELLE"], existing?.Recurrence ?? "AUCUNE");
        SmartDialogHost.PutInCol(row2, pDur, 0);
        SmartDialogHost.PutInCol(row2, pRec, 1);
        var txtNotes = dlg.AddTextField(s2, "Ordre du jour / notes", existing?.Notes ?? "", multiline: true);

        AppointmentEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtTitle.Text)) return "L'objet du rendez-vous est obligatoire.";
            if (!dp.SelectedDate.HasValue) return "Veuillez choisir une date.";
            if (!TimeSpan.TryParse(cbTime.Text.Trim(), out var ts)) return "Heure invalide (format HH:mm, ex. 09:30).";
            if (!int.TryParse(cbDur.Text.Trim(), out var dur) || dur < 5 || dur > 1440) return "Durée invalide (5 à 1440 minutes).";

            var localStart = dp.SelectedDate.Value.Date.Add(ts);
            var startMs = new DateTimeOffset(DateTime.SpecifyKind(localStart, DateTimeKind.Local)).ToUnixTimeMilliseconds();

            result = (existing ?? new AppointmentEntity(Formatters.NewUuid(), "", "")) with
            {
                Title = txtTitle.Text.Trim(),
                Location = txtLoc.Text.Trim(),
                AssignedEmployee = cbEmp.Text.Trim(),
                StartsAt = startMs,
                DurationMinutes = dur,
                Recurrence = cbRec.SelectedItem?.ToString() ?? "AUCUNE",
                Notes = txtNotes.Text.Trim()
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowAppointmentDetail(Window owner, AppointmentEntity a)
    {
        var dlg = new SmartDialogHost(owner, a.Title, Formatters.FormatDateTime(a.StartsAt), isReadOnly: true);
        var s = dlg.AddSection("Détails du rendez-vous");
        dlg.AddDetailRow(s, "Date & heure", Formatters.FormatDateTime(a.StartsAt));
        dlg.AddDetailRow(s, "Durée", $"{a.DurationMinutes} min");
        dlg.AddDetailRow(s, "Lieu", a.Location);
        dlg.AddDetailRow(s, "Participant", a.AssignedEmployee);
        dlg.AddDetailRow(s, "Récurrence", a.Recurrence);
        if (!string.IsNullOrWhiteSpace(a.Notes))
        {
            var s2 = dlg.AddSection("Notes");
            s2.Children.Add(new TextBlock { Text = a.Notes, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        }
        dlg.ShowDialog();
    }

    // ====================== 8. STOCK ======================

    public static StockItemEntity? ShowStockItemDialog(Window owner, StockItemEntity? existing)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouvel article en stock" : "Modifier l'article", isNew ? "Définissez la référence, le seuil d'alerte et le prix unitaire." : existing!.Name, isNew ? "Ajouter l'article" : "Enregistrer");

        var s1 = dlg.AddSection("Identification");
        var txtName = dlg.AddTextField(s1, "Désignation", existing?.Name ?? "", required: true);
        var row1 = dlg.AddTwoColumns(s1);
        var pSku = new StackPanel();
        var txtSku = dlg.AddTextField(pSku, "Référence / SKU", existing?.Sku ?? "");
        var pCat = new StackPanel();
        var cbCat = dlg.AddComboField(pCat, "Catégorie", ["Général", "Consommables", "Pièces détachées", "Sécurité / EPI", "Carburant / Fluides", "Outillage", "Informatique"], existing?.Category ?? "Général", editable: true);
        SmartDialogHost.PutInCol(row1, pSku, 0);
        SmartDialogHost.PutInCol(row1, pCat, 1);

        var s2 = dlg.AddSection("Quantités & valorisation");
        var row2 = dlg.AddTwoColumns(s2);
        var pQty = new StackPanel();
        var txtQty = dlg.AddTextField(pQty, isNew ? "Quantité initiale" : "Quantité actuelle", (existing?.Quantity ?? 0).ToString("0.##", CultureInfo.InvariantCulture));
        var pMin = new StackPanel();
        var txtMin = dlg.AddTextField(pMin, "Seuil d'alerte", (existing?.MinThreshold ?? 5).ToString("0.##", CultureInfo.InvariantCulture));
        SmartDialogHost.PutInCol(row2, pQty, 0);
        SmartDialogHost.PutInCol(row2, pMin, 1);

        var row3 = dlg.AddTwoColumns(s2);
        var pUnit = new StackPanel();
        var cbUnit = dlg.AddComboField(pUnit, "Unité", ["unité", "boîte", "kg", "litre", "mètre", "lot", "carton"], existing?.Unit ?? "unité", editable: true);
        var pPrice = new StackPanel();
        var txtPrice = dlg.AddTextField(pPrice, "Prix unitaire (DA)", (existing?.UnitPrice ?? 0).ToString("0.##", CultureInfo.InvariantCulture));
        SmartDialogHost.PutInCol(row3, pUnit, 0);
        SmartDialogHost.PutInCol(row3, pPrice, 1);

        var s3 = dlg.AddSection("Stockage & fournisseur");
        var txtLoc = dlg.AddTextField(s3, "Emplacement / Dépôt", existing?.Location ?? "Dépôt principal");
        var txtSup = dlg.AddTextField(s3, "Fournisseur habituel", existing?.SupplierName ?? "");

        StockItemEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtName.Text)) return "La désignation de l'article est obligatoire.";
            if (!TryParseDouble(txtQty.Text, out var q) || q < 0) return "Quantité invalide.";
            if (!TryParseDouble(txtMin.Text, out var m) || m < 0) return "Seuil d'alerte invalide.";
            if (!TryParseDouble(txtPrice.Text, out var pr) || pr < 0) return "Prix unitaire invalide.";

            result = (existing ?? new StockItemEntity(Formatters.NewUuid(), "", "")) with
            {
                Name = txtName.Text.Trim(),
                Sku = txtSku.Text.Trim(),
                Category = string.IsNullOrWhiteSpace(cbCat.Text) ? "Général" : cbCat.Text.Trim(),
                Unit = string.IsNullOrWhiteSpace(cbUnit.Text) ? "unité" : cbUnit.Text.Trim(),
                Quantity = q,
                MinThreshold = m,
                UnitPrice = pr,
                Location = txtLoc.Text.Trim(),
                SupplierName = txtSup.Text.Trim()
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static (string Type, double Qty, string Reason)? ShowStockMovementDialog(Window owner, StockItemEntity item)
    {
        var dlg = new SmartDialogHost(owner, "Mouvement de stock", $"{item.Name} • Stock actuel : {item.Quantity} {item.Unit}", "Valider le mouvement");
        var s = dlg.AddSection("Détails du mouvement");
        var cbType = dlg.AddComboField(s, "Type d'opération", ["ENTRÉE", "SORTIE", "AJUSTEMENT"], "ENTRÉE");
        var txtQty = dlg.AddTextField(s, "Quantité", "1", required: true);
        var txtReason = dlg.AddTextField(s, "Motif / Référence", "", helper: "Ex. Réapprovisionnement bon #102, Chantier Alger...");

        (string, double, string)? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (!TryParseDouble(txtQty.Text, out var qty) || qty <= 0) return "La quantité doit être strictement supérieure à 0.";
            var t = cbType.SelectedItem?.ToString() ?? "ENTRÉE";
            if (t == "SORTIE" && qty > item.Quantity) return $"Stock insuffisant ({item.Quantity} {item.Unit} disponible(s)).";
            result = (t, qty, string.IsNullOrWhiteSpace(txtReason.Text) ? "Mouvement manuel" : txtReason.Text.Trim());
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowStockDetail(Window owner, StockItemEntity item, IEnumerable<StockMovementEntity> movements)
    {
        var dlg = new SmartDialogHost(owner, item.Name, $"SKU : {item.Sku} • {item.Category}", isReadOnly: true);
        var s = dlg.AddSection("Fiche article");
        dlg.AddDetailRow(s, "Stock actuel", $"{item.Quantity} {item.Unit}");
        dlg.AddDetailRow(s, "Seuil d'alerte", $"{item.MinThreshold} {item.Unit}");
        dlg.AddDetailRow(s, "Prix unitaire", Formatters.FormatCurrency(item.UnitPrice, "DZD"));
        dlg.AddDetailRow(s, "Emplacement", item.Location);
        dlg.AddDetailRow(s, "Fournisseur", item.SupplierName);
        var hist = movements.Where(m => m.StockItemId == item.Id).Take(10).ToList();
        var s2 = dlg.AddSection($"Derniers mouvements ({hist.Count})");
        if (hist.Count == 0)
            s2.Children.Add(new TextBlock { Text = "Aucun mouvement enregistré.", Foreground = Res("TextMuted"), FontSize = 12 });
        else
            foreach (var m in hist)
                dlg.AddDetailRow(s2, Formatters.FormatDateTime(m.CreatedAt), $"{m.MovementType} {m.QuantityDelta:0.##} ({m.Reason})");
        dlg.ShowDialog();
    }

    // ====================== 9. FACTURES (LIGNES DYNAMIQUES + CALCUL EXACT) ======================

    private sealed class InvoiceLineRow
    {
        public Grid Container { get; } = new() { Margin = new Thickness(0, 0, 0, 6) };
        public TextBox Desc { get; }
        public TextBox Qty { get; }
        public TextBox Price { get; }
        public TextBlock LineTotal { get; }

        public InvoiceLineRow(string desc, string qty, string price, Action onChanged, Action<InvoiceLineRow> onRemove)
        {
            Container.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2.6, GridUnitType.Star) });
            Container.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(70) });
            Container.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(110) });
            Container.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(110) });
            Container.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(36) });

            Desc = MakeBox(desc, "Désignation", onChanged);
            Qty = MakeBox(qty, "Qté", onChanged);
            Price = MakeBox(price, "PU HT", onChanged);
            LineTotal = new TextBlock { VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Right, FontWeight = FontWeights.SemiBold, FontSize = 12, Margin = new Thickness(6, 0, 6, 0), Foreground = Res("TextPrimary") };
            var del = new Button { Content = "✕", Width = 30, Height = 30, Cursor = System.Windows.Input.Cursors.Hand, Background = Res("AccentDangerContainer"), Foreground = Res("AccentDanger"), BorderThickness = new Thickness(0), ToolTip = "Supprimer cette ligne" };
            del.Click += (_, _) => onRemove(this);

            Grid.SetColumn(Desc, 0); Desc.Margin = new Thickness(0, 0, 6, 0);
            Grid.SetColumn(Qty, 1); Qty.Margin = new Thickness(0, 0, 6, 0);
            Grid.SetColumn(Price, 2); Price.Margin = new Thickness(0, 0, 6, 0);
            Grid.SetColumn(LineTotal, 3);
            Grid.SetColumn(del, 4);

            Container.Children.Add(Desc);
            Container.Children.Add(Qty);
            Container.Children.Add(Price);
            Container.Children.Add(LineTotal);
            Container.Children.Add(del);
        }

        private static TextBox MakeBox(string val, string tip, Action onChanged)
        {
            var tb = new TextBox
            {
                Text = val,
                ToolTip = tip,
                Background = Res("BgSurfaceAlt"),
                Foreground = Res("TextPrimary"),
                BorderBrush = Res("BorderSubtle"),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(7, 5, 7, 5),
                MinHeight = 30
            };
            tb.TextChanged += (_, _) => onChanged();
            return tb;
        }
    }

    public static InvoiceEntity? ShowInvoiceDialog(Window owner, InvoiceEntity? existing, double defaultVat, string currency, IEnumerable<string> contractTitles)
    {
        var isNew = existing is null;
        var dlg = new SmartDialogHost(owner, isNew ? "Nouvelle facture" : $"Modifier {existing!.InvoiceNumber}", "Ajoutez vos lignes : calcul décimal exact HT / Remise / TVA / TTC en temps réel.", isNew ? "Créer la facture" : "Enregistrer", width: 720);

        var sClient = dlg.AddSection("Client & références");
        var txtCustomer = dlg.AddTextField(sClient, "Client / Raison sociale", existing?.CustomerName ?? "", required: true);
        var row1 = dlg.AddTwoColumns(sClient);
        var pSt = new StackPanel();
        var cbStatus = dlg.AddComboField(pSt, "Statut", InvoiceStatuses, existing?.Status ?? "EN ATTENTE");
        var pPay = new StackPanel();
        var cbPay = dlg.AddComboField(pPay, "Mode de paiement", PaymentMethods, "Virement bancaire", editable: true);
        SmartDialogHost.PutInCol(row1, pSt, 0);
        SmartDialogHost.PutInCol(row1, pPay, 1);

        var row2 = dlg.AddTwoColumns(sClient);
        var pDue = new StackPanel();
        var dpDue = dlg.AddDateField(pDue, "Date d'échéance", FromEpochMs(existing?.DueDateAt) ?? DateTime.Today.AddDays(30));
        var pCtr = new StackPanel();
        var cbCtr = dlg.AddComboField(pCtr, "Contrat lié (optionnel)", new[] { "" }.Concat(contractTitles), "", editable: true);
        SmartDialogHost.PutInCol(row2, pDue, 0);
        SmartDialogHost.PutInCol(row2, pCtr, 1);

        // Lignes dynamiques
        var sLines = dlg.AddSection("Lignes de facturation (HT)");
        var colHead = new Grid { Margin = new Thickness(0, 0, 0, 4) };
        colHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2.6, GridUnitType.Star) });
        colHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(70) });
        colHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(110) });
        colHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(110) });
        colHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(36) });
        void AddHead(string t, int col, HorizontalAlignment ha = HorizontalAlignment.Left)
        {
            var tb = new TextBlock { Text = t, FontSize = 11, Foreground = Res("TextMuted"), FontWeight = FontWeights.SemiBold, HorizontalAlignment = ha, Margin = new Thickness(0, 0, 6, 0) };
            Grid.SetColumn(tb, col);
            colHead.Children.Add(tb);
        }
        AddHead("Désignation", 0); AddHead("Qté", 1); AddHead("PU HT", 2); AddHead("Total HT", 3, HorizontalAlignment.Right);
        sLines.Children.Add(colHead);

        var linesHost = new StackPanel();
        sLines.Children.Add(linesHost);
        var lines = new List<InvoiceLineRow>();

        var sTax = dlg.AddSection("Remise, TVA & totaux");
        var row3 = dlg.AddTwoColumns(sTax);
        var pDisc = new StackPanel();
        var txtDisc = dlg.AddTextField(pDisc, "Remise (%)", (existing?.DiscountPercent ?? 0).ToString("0.##", CultureInfo.InvariantCulture));
        var pVat = new StackPanel();
        var txtVat = dlg.AddTextField(pVat, "TVA (%)", (existing?.VatRatePercent ?? defaultVat).ToString("0.##", CultureInfo.InvariantCulture));
        SmartDialogHost.PutInCol(row3, pDisc, 0);
        SmartDialogHost.PutInCol(row3, pVat, 1);

        var lblSubtotal = new TextBlock { Foreground = Res("TextMuted"), FontSize = 12.5 };
        var lblVat = new TextBlock { Foreground = Res("TextMuted"), FontSize = 12.5, Margin = new Thickness(0, 2, 0, 0) };
        var lblTotal = new TextBlock { Foreground = Res("AccentSuccess"), FontSize = 18, FontWeight = FontWeights.Bold, Margin = new Thickness(0, 6, 0, 0) };
        var totalBox = new Border
        {
            Background = Res("BgSurfaceAlt"),
            BorderBrush = Res("BorderSubtle"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(8),
            Padding = new Thickness(12, 10, 12, 10),
            Margin = new Thickness(0, 4, 0, 6)
        };
        var tStack = new StackPanel();
        tStack.Children.Add(lblSubtotal);
        tStack.Children.Add(lblVat);
        tStack.Children.Add(lblTotal);
        totalBox.Child = tStack;
        sTax.Children.Add(totalBox);

        var txtNotes = dlg.AddTextField(sTax, "Conditions / notes", "", multiline: true);

        void Recalc()
        {
            var items = new List<(decimal Qty, decimal Price)>();
            foreach (var r in lines)
            {
                TryParseDecimal(r.Qty.Text, out var q);
                TryParseDecimal(r.Price.Text, out var p);
                if (q < 0) q = 0; if (p < 0) p = 0;
                items.Add((q, p));
                r.LineTotal.Text = Formatters.FormatCurrency(q * p, currency);
            }
            TryParseDecimal(txtDisc.Text, out var disc);
            TryParseDecimal(txtVat.Text, out var vat);
            var totals = Formatters.CalculateInvoiceTotals(items, disc, vat);
            lblSubtotal.Text = $"Sous-total HT : {Formatters.FormatCurrency(totals.SubtotalHt, currency)}   •   Remise : -{Formatters.FormatCurrency(totals.DiscountAmount, currency)}   •   Base taxable : {Formatters.FormatCurrency(totals.TaxableHt, currency)}";
            lblVat.Text = $"TVA ({Math.Clamp(vat, 0, 50):0.##} %) : {Formatters.FormatCurrency(totals.VatAmount, currency)}";
            lblTotal.Text = $"Total TTC : {Formatters.FormatCurrency(totals.TotalTtc, currency)}";
            dlg.IsDirty = true;
            dlg.ClearError();
        }

        void AddLine(string desc, string qty, string price)
        {
            InvoiceLineRow? rowRef = null;
            rowRef = new InvoiceLineRow(desc, qty, price, Recalc, r =>
            {
                if (lines.Count <= 1) return;
                lines.Remove(r);
                linesHost.Children.Remove(r.Container);
                Recalc();
            });
            lines.Add(rowRef);
            linesHost.Children.Add(rowRef.Container);
        }

        // Préremplir les lignes depuis un enregistrement existant
        if (existing is not null && !string.IsNullOrWhiteSpace(existing.ItemsSummary))
        {
            var parsed = existing.ItemsSummary.Split('\n')
                .Select(l => l.Trim().TrimStart('•', '-').Trim().Split('|').Select(p => p.Trim()).ToArray())
                .Where(p => p.Length == 3 && !string.IsNullOrWhiteSpace(p[0]))
                .ToList();
            if (parsed.Count > 0)
                foreach (var p in parsed) AddLine(p[0], p[1], p[2]);
            else
                AddLine(existing.ItemsSummary.Split("--- [MÉTADONNÉES] ---")[0].Trim(), "1", existing.SubtotalHt.ToString("0.##", CultureInfo.InvariantCulture));
        }
        else
        {
            AddLine("", "1", "0");
        }

        var btnAddLine = SmartDialogHost.CreateButton("+ Ajouter une ligne", isPrimary: false);
        btnAddLine.HorizontalAlignment = HorizontalAlignment.Left;
        btnAddLine.Margin = new Thickness(0, 4, 0, 4);
        btnAddLine.Click += (_, _) => { AddLine("", "1", "0"); Recalc(); };
        sLines.Children.Add(btnAddLine);

        txtDisc.TextChanged += (_, _) => Recalc();
        txtVat.TextChanged += (_, _) => Recalc();
        Recalc();
        dlg.IsDirty = false;

        InvoiceEntity? result = null;
        dlg.ValidateAndBuild = () =>
        {
            if (string.IsNullOrWhiteSpace(txtCustomer.Text)) return "Le nom du client est obligatoire.";
            if (!TryParseDecimal(txtDisc.Text, out var disc) || disc < 0 || disc > 100) return "La remise doit être comprise entre 0 et 100 %.";
            if (!TryParseDecimal(txtVat.Text, out var vat) || vat < 0 || vat > 50) return "La TVA doit être comprise entre 0 et 50 %.";

            var validLines = new List<(string Desc, decimal Qty, decimal Price)>();
            foreach (var r in lines)
            {
                if (string.IsNullOrWhiteSpace(r.Desc.Text)) continue;
                if (!TryParseDecimal(r.Qty.Text, out var q) || q <= 0) return $"Quantité invalide pour « {r.Desc.Text} ».";
                if (!TryParseDecimal(r.Price.Text, out var p) || p < 0) return $"Prix unitaire invalide pour « {r.Desc.Text} ».";
                validLines.Add((r.Desc.Text.Trim().Replace("|", "/"), q, p));
            }
            if (validLines.Count == 0) return "Veuillez saisir au moins une ligne de facturation.";

            var totals = Formatters.CalculateInvoiceTotals(validLines.Select(l => (l.Qty, l.Price)), disc, vat);
            var linesText = string.Join("\n", validLines.Select(l => $"• {l.Desc} | {l.Qty.ToString("0.##", CultureInfo.InvariantCulture)} | {l.Price.ToString("0.##", CultureInfo.InvariantCulture)}"));
            var metaParts = new List<string>();
            if (!string.IsNullOrWhiteSpace(cbPay.Text)) metaParts.Add($"paiement={cbPay.Text.Trim()}");
            if (!string.IsNullOrWhiteSpace(cbCtr.Text)) metaParts.Add($"contrat={cbCtr.Text.Trim()}");
            if (!string.IsNullOrWhiteSpace(txtNotes.Text)) metaParts.Add($"notes={txtNotes.Text.Replace("\n", " ").Trim()}");
            var summary = metaParts.Count > 0 ? $"{linesText}\n\n--- [MÉTADONNÉES] ---\n{string.Join("\n", metaParts)}" : linesText;

            result = (existing ?? new InvoiceEntity(Formatters.NewUuid(), "", "", "", "", 0)) with
            {
                CustomerName = txtCustomer.Text.Trim(),
                ItemsSummary = summary,
                SubtotalHt = (double)totals.TaxableHt,
                DiscountPercent = (double)disc,
                VatRatePercent = (double)vat,
                VatAmount = (double)totals.VatAmount,
                TotalTtc = (double)totals.TotalTtc,
                Currency = currency,
                Status = cbStatus.SelectedItem?.ToString() ?? "EN ATTENTE",
                IssueDateAt = existing?.IssueDateAt is > 0 ? existing.IssueDateAt : Formatters.NowMs(),
                DueDateAt = ToEpochMs(dpDue.SelectedDate)
            };
            return null;
        };
        return dlg.ShowDialog() == true ? result : null;
    }

    public static void ShowInvoiceDetail(Window owner, InvoiceEntity inv)
    {
        var dlg = new SmartDialogHost(owner, inv.InvoiceNumber, $"{inv.CustomerName} • {inv.Status}", isReadOnly: true);
        var s1 = dlg.AddSection("Synthèse financière");
        dlg.AddDetailRow(s1, "Statut", inv.Status);
        dlg.AddDetailRow(s1, "Client", inv.CustomerName);
        dlg.AddDetailRow(s1, "Émise le", Formatters.FormatDate(inv.IssueDateAt));
        dlg.AddDetailRow(s1, "Échéance", Formatters.FormatDate(inv.DueDateAt));
        dlg.AddDetailRow(s1, "Base HT", Formatters.FormatCurrency(inv.SubtotalHt, inv.Currency));
        dlg.AddDetailRow(s1, $"TVA ({inv.VatRatePercent:0.##} %)", Formatters.FormatCurrency(inv.VatAmount, inv.Currency));
        dlg.AddDetailRow(s1, "Total TTC", Formatters.FormatCurrency(inv.TotalTtc, inv.Currency));
        var s2 = dlg.AddSection("Détail des prestations");
        s2.Children.Add(new TextBlock { Text = inv.ItemsSummary, TextWrapping = TextWrapping.Wrap, FontSize = 12.5 });
        dlg.ShowDialog();
    }
}
