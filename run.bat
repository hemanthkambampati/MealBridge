@echo off
rem Edit these values for your computer, then run build.bat and run.bat
set DB_URL=jdbc:mysql://localhost:3306/mealbridge?useSSL=false^&allowPublicKeyRetrieval=true^&characterEncoding=UTF-8^&serverTimezone=UTC
set DB_USER=root
set DB_PASS=your_mysql_password
set ADMIN_EMAIL=admin@mealbridge.local
set ADMIN_PASSWORD=ChangeThis12345
rem set SCHEMA_FILE=schema.sql
java -cp "out;lib/*" com.mealbridge.Main
