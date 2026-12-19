# На каком адресе публиковать UDP-порты приёма (5000 и 10080): 0.0.0.0 или адрес сетевой карты.
#
# Docker отвечает телефону с сокета на 0.0.0.0, и дорогу ответу выбирает Windows — по таблице
# маршрутов. Включённый VPN забирает маршрут в интернет себе, ответ уходит в туннель, и телефон
# из сотовой сети его не получает. По домашнему Wi-Fi при этом всё работает, поэтому бондинг
# молча живёт на одном линке. Сокет, привязанный к адресу сетевой карты, отвечает через неё.
#
# Без VPN оставляем 0.0.0.0: привязка к адресу ломается, когда роутер выдал компьютеру другой.
# Любая ошибка — тоже 0.0.0.0, то есть как было раньше.
$ProgressPreference = 'SilentlyContinue'
$bind = '0.0.0.0'
try {
  $physical = @(Get-NetAdapter -Physical | Where-Object Status -eq 'Up' | Select-Object -ExpandProperty ifIndex)
  $via = Find-NetRoute -RemoteIPAddress '1.1.1.1' -ErrorAction Stop | Select-Object -First 1
  if ($physical.Count -gt 0 -and $physical -notcontains $via.InterfaceIndex) {
    $route = Get-NetRoute -AddressFamily IPv4 -DestinationPrefix '0.0.0.0/0' -InterfaceIndex $physical -ErrorAction Stop |
      Where-Object NextHop -ne '0.0.0.0' |
      Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
    if ($route) {
      $ip = (Get-NetIPAddress -AddressFamily IPv4 -InterfaceIndex $route.ifIndex -ErrorAction Stop |
        Where-Object PrefixOrigin -ne 'WellKnown' | Select-Object -First 1).IPAddress
      if ($ip) { $bind = $ip }
    }
  }
} catch { }
$bind
