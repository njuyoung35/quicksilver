default:
    @just --list

# Check the project toolchain.
doctor:
    mise x -- bb doctor

repl:
    LC_ALL=C.UTF-8 mise x -- clj -A:dev

# Run the same static checks and unit tests as CI.
check:
    mise x -- bb check

# Run Polylith unit tests alone.
test:
    mise x -- bb test

# Run clj-kondo without the other checks.
lint:
    mise x -- clj-kondo --lint scripts components bases

# Show the Polylith workspace structure.
poly-info:
    mise x -- clojure -M:poly info

# Check Polylith boundaries.
poly-check:
    mise x -- clojure -M:poly check

# Show the working tree and recent commits.
status:
    mise x -- git status -sb
    mise x -- git log -5 --oneline
