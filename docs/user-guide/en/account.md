# Accounts and Passwords

Accounts in XIAOAI are created by an administrator or imported from Excel; accounts cannot be created from the sign-in page and anonymous access is not available. This page first walks through the screens ([People & Permissions: People](./account#people-permissions-people), [People & Permissions: User groups](./account#people-permissions-user-groups), [People & Permissions: Login log and change log](./account#people-permissions-login-log-and-change-log), [Granting subject access: Members & access](./account#granting-subject-access-members-access), [My account and changing your password](./account#my-account-and-changing-your-password), [What regular users see](./account#what-regular-users-see)), then gives the rules for sign-in, password changes, lockout, disabling and API keys. Administrators maintain accounts, user groups and group subject grants under **People & Permissions**; regular users change their own password under **Settings → My account** and manage personal keys under **Settings → API keys**.

## Signing in

- Sign in with the login name and initial password provided by an administrator. Login names are case-insensitive and surrounding spaces are ignored.
- Accounts created by an administrator, imported from Excel, or reset by an administrator must change their password at first sign-in: signing in opens the change-password page, other pages lead back to it until the password is changed, and only the password change is available.
- Failed sign-ins all report "invalid credentials" and do not reveal whether the account is missing, disabled or locked.

## Changing your password

- When a first sign-in requires a password change, fill in the change-password page; later changes use **Settings → My account**. Enter the current password, the new password and the confirmation. The new password needs at least 8 characters and at most 72 bytes in UTF-8 (a Chinese character takes 3 bytes, so at most 24 Chinese characters).
- After a successful change the client switches to the new token: a change on **My account** keeps the current page signed in, while the first sign-in change enters the workspace. Sign-ins in other browsers or devices stop working at once. Your own API keys keep working.
- A wrong current password counts as a failed sign-in: 5 consecutive failures lock the account for 15 minutes, and a locked account cannot change its password.

## Forgot password or locked account

- **Forgot password**: ask an administrator to reset it under **People & Permissions**. The administrator gives you a temporary password and you must change it at first sign-in. Every existing web sign-in and all API keys of the account stop working at once; create new API keys afterwards. The role, organization, department, user groups and askable subjects stay the same.
- **Locked account**: 5 consecutive wrong passwords lock the account for 15 minutes. While locked, even the correct password is rejected; wait for the lock to expire. Existing web sign-ins and API keys in active use are not affected. If you need access immediately, ask an administrator to reset the password, which clears the lock at once.
- **Disabled account**: while disabled you cannot sign in, and existing web sign-ins and API keys are rejected on their next request. After the account is enabled again, unexpired sign-ins and API keys work again. To invalidate them permanently, ask an administrator to reset the password.

## Account details

- The login name cannot be changed after creation; an administrator maintains the display name, role, organization, department and user groups.
- There are two roles: administrators configure the platform and see everything; regular users only see and query the business subjects granted to them as askable.
- A regular user only sees granted subjects, and can select published services that contain at least one askable subject. Data sources, MCP services and People & Permissions are not available in the sidebar; Settings provides the password change and personal API keys.
- Role, status and subject grant changes take effect on the next request.

## API keys

- API keys let scripts and programs call `/v1/**` interfaces. They cannot call MCP endpoints; MCP clients use the service key of the service.
- Create a key under **Settings → API keys** with a name and an expiry (never, or 7/30/90/180/365 days). The plaintext key is shown only once at creation; copy it immediately. The list afterwards shows only a mask such as `sk_ab12***cd34`.
- Deleting a key takes effect immediately. Each user can only view and delete their own keys.
- Changing your own password keeps your API keys. When an administrator resets the password, all API keys of the account are deleted.
- API keys of a disabled account are rejected; after the account is enabled again, unexpired keys work again.

## People & Permissions: People

Open **People & Permissions** under the **Administration** group in the sidebar. The page has four tabs at the top: **People**, **User groups**, **Login log** and **Change log**; **People** opens by default.

The people page uses a tree-and-table layout. On the left is the **Organization & departments** tree with an **All people** row and a **Search organization or department** box at the top. The tree lists each level 1 organization and, when accounts have no organization, **Unassigned organization**. Each named organization contains its department nodes and an **Unassigned department** node; child nodes under **Unassigned organization** are department names of accounts that have a department but no organization. Every node shows its person count. Click a node to filter the people table on the right on the server. An organization node selects every account in that organization. **Unassigned department** under an organization selects accounts in that organization with no department. **Unassigned organization** selects all accounts with no organization, and its department child nodes narrow that set by department. Click **All people** to clear the tree filter. Above the table on the right is the **Search name or login name** box; the toolbar no longer has a separate department dropdown. Keyword search, the selected tree node, page changes and page size work together. Each row shows the name and login name, along with the department, role, status and last sign-in time (never signed in is shown as **Never**). When filters match nobody, the page shows **No people match the filters**; click **Clear filters** to show everyone again.

**Create an account**: click **New person** at the top right and fill in the dialog:

- Name (required, at most 64 characters)
- Login name (required, at most 64 characters; case-insensitive, saved in lowercase, cannot be changed after creation)
- Initial password (required, at least 8 characters and at most 72 UTF-8 bytes)
- **Organization** and **Department** (both optional): **Organization** is the level 1 organization (such as a business unit or subsidiary) and **Department** is the level 2 department (such as Quality or Warehouse). The form shows **Organization** first and **Department** second. For each field, pick an existing value or type a new name; each field has its own hint below it. Both values also serve as user attributes for row-level data permissions. They do not change menu roles or user group subject grants.
- Role (**User** by default; **Administrator** is the other option)
- User groups (optional; only non-built-in groups are listed, and a checked group makes the person a member who receives its subject grants)

Click **Create**. On success the page reports **Person created**. New accounts are active and must change their password on first login.

**Edit an account**: click a person in the table on the right. The detail panel shows the name, login name and an **Edit** button at the top. Click **Edit** to change the name, organization, department or role (**Organization** and **Department** accept existing values or new names as in the create dialog), then click **Save**; on success the page reports **Person saved**. Click **Cancel** to discard the edits. The login name is read-only and cannot be changed, and user groups are not edited here; add or remove members on the **User groups** tab instead. You cannot change your own role: the role selector is disabled and shows **You cannot change your own role.**

**Reset password**: click **Reset password** at the bottom of the detail panel. The dialog is titled **Reset password for `<name>`** and lists what happens after confirming:

- Existing sign-ins end immediately and the person must sign in with the new password
- Any account lock is cleared
- The person must change the password on next sign-in
- Every `sk_` API key of the person is deleted

Enter **New password** and **Confirm new password** (at least 8 characters and at most 72 UTF-8 bytes; both entries must match) and click **Reset password**. On success the page reports **Password reset for `<name>`**.

**Disable and enable**: click **Disable** at the bottom of the detail panel. The confirmation is titled **Disable `<name>`?** and explains that the account cannot sign in once disabled, any open page signs out on its next action, and the old sign-in token and `sk_` API keys are rejected on their next request and work again after the account is re-enabled. Click **Disable** to confirm; the page reports **Disabled `<name>`**, the status changes to **Disabled**, and the button becomes **Enable**. Click **Enable** to restore the account at once; the page reports **Enabled `<name>`**. You cannot disable the signed-in account: the button is disabled and shows **You cannot disable the signed-in account.**, and the detail panel notes **You cannot change the role of or disable the account you are signed in with.**

**Excel bulk import**: click **Import** in the list toolbar to open the **Import people** dialog. It has three steps and accepts up to 500 accounts per file:

1. Download template: click **Download template** and fill in the seven columns as the instructions in the template describe: name, login name, initial password, department, organization, role and user groups. The login name and initial password columns are text-formatted; keep them in text format. After the download the page shows **Downloaded**.
2. Choose file and preview: click **Choose file** and pick a filled `.xlsx` file of at most 10 MB. The preview starts automatically and writes no accounts. The result first shows **N rows: X importable, Y with errors**, followed by the note **Imported accounts are created as active with the role from the file (USER when blank); imported accounts must change their password on first login.** When there are errors, the **Rows with errors** table lists each one with row, column and message; when every row passes, the dialog says **All X rows passed the preview and can be imported.** A file that is not `.xlsx`, is empty or exceeds 10 MB is rejected immediately with **Only .xlsx files can be selected**, **The file is empty** or **The file exceeds 10 MB**, and no preview runs. After fixing the file, choose it again with **Replace file**; when the preview request fails, click **Preview again** to check the same file again.
3. Confirm import: once the preview passes, the dialog states **Creates X active accounts. Each account must change its password on first login.** Click **Confirm import**. On success the page reports **Imported X account(s); imported accounts must change their password on first login.** and the dialog closes. While the preview has any error row or no row can be imported, **Confirm import** stays disabled (**Fix the error rows and preview again before importing.**). If new error rows appear at confirmation time (for example, a login name has been created meanwhile), no account is created, the dialog reports **The import file has errors in X row(s); no accounts were created** and **Fix the file and choose it again to preview.**, and lists the reasons in the **Rows with errors** table; fix the file and preview again before importing. Import only creates accounts and never changes existing ones.

Clicking a row in the people table on the right shows the person's name, login name, department, organization, role, status, last login time and user groups in the right panel. Below that, **Askable subjects** lists the subjects the person can ask and where each grant comes from (**Personal grant**, **Group `<group name>`** or **Everyone**), or **No askable subjects yet** when there are none. With nobody selected, the panel shows **Select a person to view details**.

## People & Permissions: User groups

Open **People & Permissions** in the sidebar and switch to the **User groups** tab. A **User group** grants askable subjects to its members in batches. It differs from an account **Role** (**Administrator** or **User**): the role controls which menus and features an account can use, while a user group controls which subjects its members can ask about. On the left is a narrow user group list with the **Search user groups** box above it; each row shows the group name and member count. The built-in **Everyone** group carries the **Built-in** tag and the description **Everyone is a built-in group that contains every account.** On the right is the detail of the selected group, where **Members** and **Askable subjects** sit side by side.

**Create a user group**: click **New user group** at the top right, fill in **User group** (required, at most 64 characters) and **Description** (optional, at most 256 characters), then click **Create**. On success the page reports **User group created**. A new group has no members and no subject grants.

**Rename or edit the description**: select a group and click **Edit** at the top of the detail panel on the right. Change the **User group** name or **Description** and click **Save**. On success the page reports **User group saved**.

**Delete a user group**: click **Delete** at the top of the detail panel. The confirmation is titled **Delete user group “`<name>`”?** and states **Its memberships and subject grants are removed together with the group.** Click **Delete** to confirm; on success the page reports **Deleted user group “`<name>`”.**

**Add members**: select a non-built-in group and click **Add members** in the **Members (N)** section to open **Add members to `<name>`**. The dialog lists only active accounts: type a name or login name in the search box, check one or more people to add them in one batch (the footer shows **N selected**) and click **Add**. On success the page reports **Added N members**. Accounts that are already members do not appear in the list.

**Remove a member**: click **Remove** beside a member. The confirmation is titled **Remove `<name>` from `<group>`?** and states **The member will no longer receive subject permissions from this group.** After confirming, the page reports **Removed `<name>` from the group**.

**View askable subjects**: the **Askable subjects** section beside **Members** lists the subjects granted to the group, or **No askable subjects** when there are none.

**Grant or revoke subjects in one batch**: click **Grant subjects** in the **Askable subjects** section to open **Grant subjects to `<name>`**. The dialog shows subjects as a checkbox list rather than a dropdown. Each item shows the subject name and its data source name, so subjects with the same name stay distinguishable. Already-granted subjects carry the **Granted** tag. Check an ungranted subject to add a grant, or uncheck a granted subject to revoke it. Above the list you can:

- Search by subject name or data source name in **Search subject or data source**.
- Filter the list with **All**, **Not granted** or **Granted**.
- Click **Select filtered** to check every subject in the current result, or **Unselect filtered** to uncheck them.

The footer shows **N selected** and the change summary **Grant X, revoke Y**. Click **Save grants** to submit once. The server applies all additions and revocations in one transaction: if any subject or principal fails validation, none of the batch takes effect. Grants that already exist and revocations of grants that are already gone are skipped. On success the page reports **Subject grants saved** and closes the dialog. Members can use newly granted subjects on their next question.

**Revoke a single subject grant**: click **Revoke** beside a subject in the **Askable subjects** list. The confirmation is titled **Revoke the subject “`<name>`” from `<group>`?** and states **Members who only get this subject through the group will be rejected on their next question.** After confirming, the page reports **Revoked subject “`<name>`”.**

**The built-in Everyone group** contains every account. It cannot be renamed or have its description edited, cannot be deleted, and its members cannot be added or removed; its members section only says **Includes all accounts; members cannot be added or removed.** It still lists askable subjects. You can click **Grant subjects** to grant and revoke subjects in one batch in the dialog, or click **Revoke** on individual rows. A subject granted to Everyone applies to every account.

## People & Permissions: Login log and change log

**Login log**: open **People & Permissions** and switch to the **Login log** tab. Every sign-in attempt is recorded as one row. Above the list are the search box **Search login name** and the result filter (default **All results**). The columns are:

- Time
- Login name
- Result: **Success**, **Wrong password**, **Unknown account**, **Locked** or **Disabled**
- Source address: the address the sign-in came from, or **—** when none was recorded
- Client: the browser or client identifier (User-Agent) of the sign-in, or **—** when none was recorded

The refresh button at the top right reloads the current filter result. With no records the page shows **No login records yet**; when filters match nothing it shows **No login records match the filters** and offers **Clear filters** to show everything again. Login logs are kept for 190 days by default.

**Change log**: open **People & Permissions** and switch to the **Change log** tab. Administrative actions on accounts, user groups, grants, data sources, subjects, MCP services and other objects are recorded here. Above the list are the search box **Search object or operator** and the action filter (default **All actions**). The columns are:

- Time
- Operator
- Action: **Create**, **Update**, **Delete**, **Enable**, **Disable**, **Test connection**, **Export**, **Rotate key**, **Reset password** or **Change password**
- Object: the object name (the login name for a person), with the object type on the next line (Person, User group, User group member, Subject, Subject grant, Data source, MCP service, User attribute definition, Person attribute or Row policy)
- Change: the edited fields as **Field: old value → new value**, several joined with **;** (for example **Role: User → Administrator**); a new object with only new values shows **Field: value**; when nothing can be shown it is **—**

The refresh button at the top right reloads the current filter result. When filters match nothing the page shows **No change records match the filters** and offers **Clear filters** to show everything again.

## Granting subject access: Members & access

Open **Data Subjects** under the **Data assets** group in the sidebar, open a subject and click the **Members & access** tab at the top (only administrators see this tab). The member list is on the left and **Check access** is on the right.

**Member list**: below the heading the page explains **Manage the people and groups who can ask this subject**. The top right has the **Add members** button, and below the heading are the search box **Search members or groups** and a refresh button. The columns are:

- Member / Group: the member name (login name on the next line), the group name (member count on the next line) or **All users** (count on the next line)
- Type: **User**, **Group** or **All**
- Granted by
- Granted at
- Actions: **Remove**

The search box filters the current list by name, login name or group name. With no members the page shows **No members yet** and **Add users, groups or all users so they can ask this subject.**; when the filter matches nothing it shows **No matching members**.

**Add members**: click **Add members** to open the dialog of the same name, which states **Choose users, groups or all users to let them ask this subject.** The **Search and select users or groups** list allows multiple selections:

- **Groups**: lists user groups and the built-in **All users**. Choosing **All users** lets every account ask this subject;
- **Users**: lists people, and typing a name or login name in the list searches for more people.

Typing a keyword filters both groups; clear the keyword to see all groups and **All users** again. Objects that already have a grant are marked **Already granted** and cannot be selected again. After choosing, click **Add**. When everything succeeds the page reports **Added N members** and closes the dialog; on a partial failure it reports **Added X members; Y could not be added.** and keeps the selections that were not added.

**Remove a member**: click **Remove** on a row. The confirmation is titled **Remove member?** and reads differently by object type:

- User: **After removal, `<name>` can no longer ask this subject.**
- Group: **After removal, members of the group “`<name>`” can no longer ask this subject; other grants are unchanged.**
- All users: **After removal, users without a personal or group grant can no longer ask this subject.**

Click **Remove** to confirm; on success the page reports **Removed `<name>`**. The removal takes effect on the next request.

**Check access**: search for and select a person in the **Person** list under **Check access** on the right. Before a person is selected the page shows **Select a person to see whether they can ask this subject and why.**; after selecting one it shows:

- Result: **Can ask** or **Cannot ask**
- Source: when the person can ask, every source that grants this subject (**Personal grant**, **Group `<group name>`** or **All users**); when the person cannot ask, **—**

If no published MCP service references this subject yet, the top of the page shows **No published services yet** and **This subject is not part of any published MCP service yet, so employees cannot ask these data through a service.** In that case employees cannot ask through a service even after a grant; publish the service that references this subject first.

## My account and changing your password

**My account**: click **Settings** at the bottom of the sidebar; **My account** opens by default (regular users see only **My account** and **API Keys** under Settings). The **Account details** section shows the name, sign-in name and role (**Administrator** or **Regular user**). The **Change password** section below says **This page stays signed in after the change; the old password and sign-ins in other browsers stop working.** Fill in:

- Current password
- New password (at least 8 characters and at most 72 UTF-8 bytes)
- Confirm new password

Click **Save new password**. On success the page reports **Password changed**; the current page stays signed in, sign-ins in other browsers or devices stop working at once, and your own API keys keep working. A wrong current password shows **Current password is incorrect** under the form and moves the cursor back to **Current password**. A new password that breaks the rules or does not match the confirmation shows **Password must be at least 8 characters**, **Password must not exceed 72 UTF-8 bytes** or **Passwords do not match**.

**The change-password page after first sign-in or a reset**: an account that must change its password goes straight to the **Change password** page after signing in; the page says **Change your password before continuing after the first sign-in or a password reset.** Until the password is changed, visiting any other page leads back here. The form has the same fields as above (current password, new password and confirmation) and the **Save new password** button; after a successful change the client enters the workbench. The **Sign Out** link below the form lets you leave without changing the password. While the change request is in flight, **Sign Out** is unavailable.

A signed-in user who does not need a password change and opens the change-password address `/change-password` directly is taken to **My account**.

If another tab in the browser is signed in with an account that must change its password, the next request from the current page is rejected by the server and the whole page switches to the change-password page.

## What regular users see

A regular user (role **User**) lands on the **Workbench** after signing in:

- The **Start asking** button at the top opens the Ask Data page.
- The **Subjects I can ask** card lists up to the first eight business subjects you can ask about; **All subjects** opens the **Askable subjects** list page, and clicking a subject opens its read-only content (the Overview, Tables, Metrics, Terms and Concepts tabs).
- The **Recent sessions** card lists recent Ask Data sessions; **All sessions** opens the session history on the Ask Data page; a session without a title is shown as **Untitled session**.
- When no subject has been granted yet, **Subjects I can ask** shows **No subjects available yet.** and **Ask an administrator to grant you access to a subject.**; when there are no sessions, **Recent sessions** shows **No sessions yet. Choose Start asking to begin.**

The sidebar for a regular user shows only four entries (**Ask Data** at `/chat`, **Workbench** at `/`, **Askable subjects** at `/subjects` and **MCP Services** at `/mcp-services`, where regular users browse published services that include their granted subjects and manage personal MCP connections) and **Settings** at the bottom, whose tabs are only **My account** and **API Keys**. It does not show **Data Sources**, **People & Permissions** or any other admin entries, and it does not render group captions such as **Workspace**, **Data assets**, **Delivery** or **Administration**. Every sidebar item shown is a link you can click.

On the **Askable subjects** list page, both the page title and the header location read **Askable subjects**, and only subjects granted by an administrator are listed. The search box placeholder is **Search subject name or description…**. When you have no granted subjects yet, the page shows **No askable subjects yet** and **Ask your administrator to grant subject access. Granted subjects appear here.** When a search finds nothing, it shows no matching results and a **Clear search** button. There is no **Create subject** button and no edit or delete action on cards or rows. A subject detail page shows **Askable subjects › `<subject name>`** in the header breadcrumbs, keeps the five read-only tabs (**Overview**, **Tables**, **Metrics**, **Terms** and **Concepts**) and offers a **Start asking** primary button in the header that opens Ask Data.

A regular user only sees business subjects granted as askable. Opening an administrator address such as **Data Sources**, **People & Permissions** or a subject's **Members & access** tab directly leads back to the workbench home page; **MCP Services** opens the published services and personal MCP connection view.

**Selecting a service when asking data**: on the **Ask Data** page, click the service button below the input box (it shows **Select data service** when nothing is selected, or **No MCP services available.** when there is no service to choose) and pick a service from the **MCP query service** list, optionally filtering with a keyword; choose **No service selected** to clear the selection. You can also type `@` in the input box and pick a service from the list that appears. The list contains only published MCP services whose live version includes at least one askable subject. With a service selected you can query that service's business data in the conversation; without one you can still ask about metric definitions and business terms (the page says **Ask about metrics and terms, or select a data service to query business data.**). A granted subject must be included in a published service before its service can be selected when asking data.

## Rules for administrators

- **Create an account**: fill in login name, display name, initial password (at least 8 characters and at most 72 bytes in UTF-8), role (regular user by default), organization, department and user groups. The login name must differ from existing accounts. **Organization** (level 1, such as a business unit or subsidiary) and **Department** (level 2, such as Quality or Warehouse) accept an existing value or a new name, with organization before department and a hint below each field. Both also write to the user attributes used by row-level data permissions; they do not change menu roles or user group subject grants.
- **People list (tree and table)**: the **Organization & departments** tree on the left contains **All people**, **Unassigned organization**, each department under an organization and **Unassigned department** nodes, with counts. Clicking a node makes the server filter the people table on the right by that organization or department; you can combine it with the keyword box and pagination. The toolbar has no separate department dropdown. Click a person row in the table to view details, edit, reset the password or disable the account in the detail panel. On **Edit account**, the login name is read-only and you can change display name, role, organization and department; user groups are adjusted on the **User groups** page.
- **Excel bulk import**: download the template first. Columns are display name, login name, initial password, department, organization, role (blank means regular user) and user groups (several separated by commas or ideographic commas, and the groups must already exist). Preview writes nothing; if any row has an error, the whole file is rejected. Imported accounts are active and must change their password at first sign-in. Numeric login names or passwords, unknown roles and missing groups are reported as row errors. Each file holds at most 500 rows; import only creates accounts and never changes existing ones.
- **Disable and enable**: a disabled account cannot sign in, and existing web sign-ins and API keys are rejected on the next request. After enabling, unexpired credentials work again. You cannot disable yourself, change your own role, or leave the platform without an active administrator.
- **Reset password**: the administrator sets a new password; old web sign-ins stop working, the lock and failed count are cleared, the account must change its password at first sign-in, and all API keys of the account are deleted.
- **User groups**: the name stays **User groups** (or **User group** for one group); groups grant askable subjects in batches and differ from account **Role** (administrator or regular user). Create, rename and delete groups, and add or remove members. The left side lists groups (name and member count); the detail of the selected group on the right places members and askable subjects side by side. Add members in a batch with **Add members**, or remove one row with **Remove**. Deleting a group removes its memberships and every subject grant issued to it. The built-in **Everyone** group cannot be renamed, deleted or have members changed.
- **Group subject grants (batch)**: click **Grant subjects** on a group's page to open the multi-select grant dialog. Check or uncheck subjects directly in the list inside the dialog (no dropdown). You can search by name or data source, filter by **All**, **Not granted** or **Granted**, and click **Select filtered** or **Unselect filtered**. Subjects with the same name also show their data source name. The footer shows the selected count and a summary of grants and revocations. Click **Save grants** to submit once; the server applies grants and revocations atomically in one transaction, so a failure applies none of the batch, and existing grants and already-revoked items are skipped. The built-in **Everyone** group supports the same batch dialog.
- **Subject grants (per subject)**: on a subject's **Members & access** page, click **Add members** to grant askable access to users, user groups or all users. Removing a grant or a user from a group takes effect on the next request. Rules on this page are unchanged. Subjects granted to all users can also be granted or revoked in one batch in the **Everyone** group on the **User groups** tab of **People & Permissions**, or revoked one by one there, or revoked by removing the **All users** row on the subject's **Members & access** page.
- Login logs record the result and source address of every sign-in attempt; change records record administrative actions on accounts, groups and grants. Login logs are kept for 190 days by default.

## Common messages

| Message | Meaning and action |
|---|---|
| Authentication failed: invalid credentials | Wrong login name or password, or the account is disabled or locked. Check the password; 5 consecutive failures lock the account for 15 minutes |
| Change your password before using this feature | First sign-in or after a password reset; change the password to continue |
| Current password is incorrect | The current password is wrong during a password change; repeated failures also lock the account |
| Cannot disable yourself, change your own role, or leave no active administrator | An administrator protection rule was triggered; use another administrator or keep at least one active administrator |
| No permission to access this resource | A regular user accessed an administrative feature or an ungranted resource; ask an administrator to grant the subject |
