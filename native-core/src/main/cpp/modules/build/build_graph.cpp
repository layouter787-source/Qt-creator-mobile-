#include "build_graph.h"

#include <algorithm>
#include <cctype>
#include <map>
#include <set>

namespace amatch::build {
namespace {

bool validId(const std::string& id) {
    if (id.empty() || id.size() > 4096) return false;
    // Task IDs embed user source paths; allow spaces and UTF-8 bytes while
    // rejecting control characters and the tab delimiter used by the JNI wire format.
    return std::all_of(id.begin(), id.end(), [](unsigned char ch) {
        return ch >= 0x80u || (std::iscntrl(ch) == 0 && ch != '\\t');
    });
}

}  // namespace

Plan createPlan(const std::vector<Task>& tasks) {
    Plan result;
    std::map<std::string, std::set<std::string>> prerequisites;
    std::map<std::string, std::set<std::string>> dependents;

    for (const auto& task : tasks) {
        if (!validId(task.id) || prerequisites.contains(task.id)) {
            result.error = "Identificador de tarefa inválido ou duplicado.";
            return result;
        }
        prerequisites.emplace(task.id, std::set<std::string>{});
        dependents.emplace(task.id, std::set<std::string>{});
    }

    for (const auto& task : tasks) {
        for (const auto& dependency : task.dependencies) {
            if (!prerequisites.contains(dependency)) {
                result.error = "A tarefa '" + task.id + "' depende da tarefa inexistente '" + dependency + "'.";
                return result;
            }
            if (dependency == task.id) {
                result.error = "A tarefa '" + task.id + "' depende de si própria.";
                return result;
            }
            prerequisites.at(task.id).insert(dependency);
            dependents.at(dependency).insert(task.id);
        }
    }

    // Ordered set makes the plan stable across machines and runs.
    std::set<std::string> ready;
    for (const auto& [id, dependencies] : prerequisites) {
        if (dependencies.empty()) ready.insert(id);
    }

    while (!ready.empty()) {
        const auto id = *ready.begin();
        ready.erase(ready.begin());
        result.orderedTaskIds.push_back(id);

        for (const auto& dependent : dependents.at(id)) {
            auto& remaining = prerequisites.at(dependent);
            remaining.erase(id);
            if (remaining.empty()) ready.insert(dependent);
        }
    }

    if (result.orderedTaskIds.size() != tasks.size()) {
        result.orderedTaskIds.clear();
        result.error = "O grafo de build contém dependências circulares.";
    }
    return result;
}

}  // namespace amatch::build
