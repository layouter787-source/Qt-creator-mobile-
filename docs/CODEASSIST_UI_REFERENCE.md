# CodeAssist UI reference

Reference repository: [tyron12233/CodeAssist](https://github.com/tyron12233/CodeAssist), branch `main`.

This map covers the project and editor flows. The AI conversation UI is outside this adaptation.

## Source organization reviewed

| CodeAssist area | Main files | What it owns |
| --- | --- | --- |
| UI contracts | `app/ide-ui-api/.../backend/FileService.kt`, `.../icons/TreeIcons.kt` | Workspace tree, file operations, tree icon registry |
| Shared components | `app/ide-ui-components/.../FileNavigator.kt`, `FileTreeSelection.kt`, `NewFileDialog.kt`, `FileOperationsDialogs.kt` | Explorer, selection/actions, create and file-operation dialogs |
| Editor chrome | `app/ide-ui-components/.../EditorChrome.kt`, `Sidebar.kt`, `BottomNav.kt`, `ToolWindowHeader.kt`, `PushDrawer.kt` | Tabs, navigation, tool windows, mobile drawer |
| App screens | `app/ide-ui-screens/.../HomeScreen.kt`, `ProjectsHomeScreen.kt`, `CreateProjectScreen.kt`, `EditorScreen.kt`, `EditorPaneArea.kt`, `SettingsHubScreen.kt` | Project entry, editor assembly, settings and supporting screens |
| Theme and editor | `app/ide-ui-core`, `app/ide-ui-editor` | Shared theme, editor behavior and rendering |

## Flow and interaction patterns

- Project selection and project creation are separate screens, with the editor assembling reusable navigation and tool-window components.
- The navigator presents project scope or all files, refresh and sort actions, module/source-root/package/file hierarchy, and contextual creation actions.
- New-file and new-folder prompts share one panel, display the destination, focus the name field, accept nested relative paths, and validate before creating.
- Rename, delete, move and copy share a consistent dialog family. Move/copy browses folders with clickable breadcrumbs; rename selects the file stem.
- File icons are resolved from the node type and extension. Module folders carry a small type badge, while source roots and languages use distinct colors.
- Editor chrome separates project navigation, open-file tabs, breadcrumbs, and bottom tool windows. The mobile drawer preserves a narrow editor strip while open.

## AMATCH adaptation

- `IdeUiMetrics` now centralizes the workspace drawer, editor reveal strip, tab strip, tree rows and indentation, dialog width and padding, and compact action sizes.
- The workspace uses one rounded dialog card for file/folder creation, typed files, rename, and line navigation. Location, helper text, validation, focus, Enter-to-confirm, and destructive confirmation stay in that shared flow.
- Move/copy now uses clickable destination breadcrumbs and the same dialog actions.
- Explorer actions have consistent 18 dp file/action marks; language file badges, module marks, and the selected bottom-navigation pill follow the CodeAssist icon and sizing patterns while keeping AMATCH colors.
- The editor, project tree, build panel, and terminal remain separate workspace surfaces. The bottom dock stays compact for the phone layout.

The AMATCH implementation uses its own Compose components, icon paths, and theme tokens; the CodeAssist repository serves as the interaction and layout reference.
