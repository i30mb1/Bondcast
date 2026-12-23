// Подключается из setup.iss, секция [Code].
//
// До 1.10.0 пароль панели, токен статистики и свой адрес сервера вписывали руками прямо в
// docker-compose.yml и start.bat, а обновление заменяет эти файлы - и панель молча
// оставалась без пароля. Теперь такие значения живут в .env рядом со start.bat, обновление
// его не трогает; вписанное по-старому переносим один раз.

function TextBetween(const Text, Start, Stop: AnsiString): AnsiString;
var
  P: Integer;
begin
  Result := '';
  P := Pos(Start, Text);
  if P = 0 then
    Exit;
  Result := Copy(Text, P + Length(Start), Length(Text));
  P := Pos(Stop, Result);
  if P > 0 then
    Result := Copy(Result, 1, P - 1);
end;

procedure KeepValue(const EnvPath, Name: String; Value: AnsiString; Quote: Boolean);
var
  Env: AnsiString;
  Line: String;
begin
  Value := Trim(Value);
  // "${" - файл уже новый, значение и так берётся из .env.
  if (Value = '') or (Pos('${', Value) = 1) then
    Exit;
  Env := '';
  LoadStringFromFile(EnvPath, Env);
  if Pos(#10 + Name + '=', #10 + Env) > 0 then
    Exit;
  Line := Value;
  if Quote then
  begin
    // В docker-compose.yml доллар писался двойным; в .env значение в кавычках берётся как есть.
    StringChangeEx(Line, '$$', '$', True);
    StringChangeEx(Line, #39, '\' + #39, True);
    Line := #39 + Line + #39;
  end;
  if (Env <> '') and (Env[Length(Env)] <> #10) then
    Line := #13#10 + Name + '=' + Line
  else
    Line := Name + '=' + Line;
  SaveStringToFile(EnvPath, Line + #13#10, True);
end;

procedure KeepHandSettings(const Dir: String);
var
  Text: AnsiString;
begin
  Text := '';
  if LoadStringFromFile(Dir + '\docker-compose.yml', Text) then
  begin
    KeepValue(Dir + '\.env', 'PANEL_USER', TextBetween(Text, '- PANEL_USER=', #10), True);
    KeepValue(Dir + '\.env', 'PANEL_PASS', TextBetween(Text, '- PANEL_PASS=', #10), True);
    KeepValue(Dir + '\.env', 'NOALBS_STATS_TOKEN', TextBetween(Text, '- NOALBS_STATS_TOKEN=', #10), True);
  end;
  Text := '';
  if LoadStringFromFile(Dir + '\start.bat', Text) then
    KeepValue(Dir + '\.env', 'HOST_IP_OVERRIDE', TextBetween(Text, 'set "HOST_IP_OVERRIDE=', '"'), False);
end;
