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

- `IdeUiMetrics` centralizes the home and editor layout: project sidebar/navigation, project and template cards, toolbar and touch sizes, workspace drawer and editor reveal strip, tabs, tree rows and indentation, tool-window headers, and dialog width and padding.
- The home flow follows the project-first structure: responsive project navigation, search and sorting, contextual project actions, template filtering, and a separate project setup form for package and Android SDK values.
- The workspace uses one rounded dialog card for file/folder creation, typed files, rename, and line navigation. Location, helper text, validation, focus, Enter-to-confirm, and destructive confirmation stay in that shared flow.
- Move/copy now uses clickable destination breadcrumbs and the same dialog actions.
- The settings hub, settings routes, project actions, explorer and workspace share one outline icon vocabulary with consistent icon marks, icon tiles, buttons, selected pills, and card radii while keeping AMATCH colors.
- The editor, project tree, build panel, and terminal remain separate workspace surfaces. The phone navigation and bottom dock use compact dimensions.

The AMATCH implementation uses its own Compose components, icon paths, and theme tokens; the CodeAssist repository serves as the interaction and layout reference.
