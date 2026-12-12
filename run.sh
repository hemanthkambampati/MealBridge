#!/bin/bash
# Edit these values for your computer, then run:  ./build.sh  and  ./run.sh
export DB_URL="jdbc:mysql://localhost:3306/mealbridge?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&serverTimezone=UTC"
export DB_USER=root
export DB_PASS=your_mysql_password
export ADMIN_EMAIL=admin@mealbridge.local
export ADMIN_PASSWORD=ChangeThis12345
# export SCHEMA_FILE=schema.sql     # uncomment to create the tables automatically on start
java -cp "out:lib/*" com.mealbridge.Main
