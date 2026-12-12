@echo off
rem Compiles the Java code. Needs JDK 17 or newer.
if not exist out mkdir out
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -d out @sources.txt && echo Build OK
