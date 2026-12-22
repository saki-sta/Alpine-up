# Alpine Box Mobile

Менеджер виртуальных машин для Android: Kotlin, Jetpack Compose, QEMU. Нужен телефон ARM64, Android 9 или новее.

## Сборка APK
GitHub Actions собирает APK автоматически при каждом push в репозиторий.
Для ручного запуска откройте вкладку **Actions → Build APK → Run workflow**.
После успешной сборки скачайте артефакт **AlpineBox-apk**.

## Что есть
- 32-bit (i386), 64-bit (x86_64), ARM64.
- Память до 60 GB в настройке; машина получает не больше 60% памяти телефона.
- Ядра CPU, диск SSD или HDD (qcow2), ISO, BIOS или UEFI (ARM64 только UEFI).
- Сеть, звук, виртуальный USB (мышь-планшет, клавиатура, образ флешки).
- Проекты, клонирование, сохранение состояния (Save state).
- Касание: левая кнопка мыши, долгое нажатие: правая, перетаскивание: с зажатой кнопкой.

## Ограничения
- Без KVM всё эмулируется программно, поэтому медленно. Начинайте с Alpine Linux или другой лёгкой системы.
- Физические USB-устройства без root не подключаются.

## Тесты ядра (Linux-компьютер с QEMU, OVMF, AAVMF)
    kotlinc app/src/main/kotlin/md/alpinebox/core/*.kt tests/CoreTest.kt -include-runtime -d t.jar && java -jar t.jar

QEMU (GPL-2.0) берётся при сборке из пакетов Termux. Если будете распространять APK, соблюдайте GPL.
`app/debug.keystore` годится только для личных сборок.
