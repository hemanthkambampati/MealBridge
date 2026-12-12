#!/bin/bash
# Compiles the Java code. Needs JDK 17 or newer.
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name "*.java") && echo "Build OK"
