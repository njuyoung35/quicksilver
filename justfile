default:
    @just --list

# Check the project toolchain.
doctor:
    mise x -- bb doctor

# Run the same static checks as CI.
check:
    mise x -- bb check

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
