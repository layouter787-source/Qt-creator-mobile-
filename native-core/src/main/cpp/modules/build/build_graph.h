#pragma once

#include <string>
#include <vector>

namespace amatch::build {

struct Task {
    std::string id;
    // IDs of prerequisite tasks which must complete first.
    std::vector<std::string> dependencies;
};

struct Plan {
    std::vector<std::string> orderedTaskIds;
    std::string error;
    bool ok() const { return error.empty(); }
};

/** Returns a deterministic topological order or an error for invalid/cyclic graphs. */
Plan createPlan(const std::vector<Task>& tasks);

}  // namespace amatch::build
