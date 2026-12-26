# Accounts and Passwords

Accounts in XIAOAI are created by an administrator or imported from Excel; accounts cannot be created from the sign-in page and anonymous access is not available. This page describes sign-in, password changes, lockout, disabling and API keys. Administrators maintain accounts, user groups and group subject grants under **People & Permissions**; regular users change their own password under **Settings → My account** and manage personal keys under **Settings → API keys**.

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

## Rules for administrators

- **Create an account**: fill in login name, display name, initial password (at least 8 characters and at most 72 bytes in UTF-8), role (regular user by default), organization, department and user groups. The login name must differ from existing accounts.
- **Excel bulk import**: download the template first. Columns are display name, login name, initial password, department, organization, role (blank means regular user) and user groups (several separated by commas or ideographic commas, and the groups must already exist). Preview writes nothing; if any row has an error, the whole file is rejected. Imported accounts are active and must change their password at first sign-in. Numeric login names or passwords, unknown roles and missing groups are reported as row errors. Each file holds at most 500 rows; import only creates accounts and never changes existing ones.
- **Edit an account**: the login name is read-only; display name, role, organization and department can be changed; user groups are adjusted on the **User groups** page by adding or removing members.
- **Disable and enable**: a disabled account cannot sign in, and existing web sign-ins and API keys are rejected on the next request. After enabling, unexpired credentials work again. You cannot disable yourself, change your own role, or leave the platform without an active administrator.
- **Reset password**: the administrator sets a new password; old web sign-ins stop working, the lock and failed count are cleared, the account must change its password at first sign-in, and all API keys of the account are deleted.
- **User groups**: create, rename, delete groups and add or remove members. Deleting a group removes its memberships and every subject grant issued to it. The built-in "Everyone" group cannot be renamed, deleted or have members changed.
- **Subject grants**: on a subject's **Members & access** page, click **Add members** to grant askable access to users, user groups or all users. Removing a grant or a user from a group takes effect on the next request. Subjects granted to all users can be reviewed and revoked one by one in the **Everyone** group under **People & Permissions → User groups**, or by removing the **All users** row on the subject's **Members & access** page.
- Login logs record the result and source address of every sign-in attempt; change records record administrative actions on accounts, groups and grants. Login logs are kept for 190 days by default.

## Common messages

| Message | Meaning and action |
|---|---|
| Authentication failed: invalid credentials | Wrong login name or password, or the account is disabled or locked. Check the password; 5 consecutive failures lock the account for 15 minutes |
| Change your password before using this feature | First sign-in or after a password reset; change the password to continue |
| Current password is incorrect | The current password is wrong during a password change; repeated failures also lock the account |
| Cannot disable yourself, change your own role, or leave no active administrator | An administrator protection rule was triggered; use another administrator or keep at least one active administrator |
| No permission to access this resource | A regular user accessed an administrative feature or an ungranted resource; ask an administrator to grant the subject |
