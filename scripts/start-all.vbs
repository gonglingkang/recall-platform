' Start all services hidden (no console windows).
Set fso = CreateObject("Scripting.FileSystemObject")
root = fso.GetParentFolderName(fso.GetParentFolderName(WScript.ScriptFullName))
logs = root & "\logs"
If Not fso.FolderExists(logs) Then fso.CreateFolder(logs)
Set sh = CreateObject("WScript.Shell")
sh.Run """" & root & "\scripts\backend.bat""", 0, False
sh.Run """" & root & "\scripts\frontend.bat""", 0, False
sh.Run """" & root & "\scripts\wecom-bot.bat""", 0, False
